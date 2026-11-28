package com.whykangkang.wrthub.ui.dashboard;

import com.whykangkang.wrthub.api.ApiCallback;
import com.whykangkang.wrthub.api.ApiError;
import com.whykangkang.wrthub.api.OpenWrtApi;
import com.whykangkang.wrthub.api.RouterApi;
import com.whykangkang.wrthub.model.ConnectedDevice;
import com.whykangkang.wrthub.model.ConnectionTracking;
import com.whykangkang.wrthub.model.NetworkDevice;
import com.whykangkang.wrthub.model.NetworkInterfaceInfo;
import com.whykangkang.wrthub.model.RouterInfo;
import com.whykangkang.wrthub.model.StorageInfo;
import com.whykangkang.wrthub.model.WiFiInfo;
import com.whykangkang.wrthub.ui.devices.ConnectedDeviceLoader;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 首页数据聚合加载器,对应 iOS DashboardViewController.performLoadData 的 DispatchGroup。
 * 并发拉取 7 个数据源,全部返回(成功或失败)后回调一次。
 * 网速靠 WAN 字节差分,故 loader 在多次刷新间保持采样状态。
 */
public class DashboardLoader {

    public interface Listener {
        void onData(DashboardData data);
    }

    private final OpenWrtApi api;
    private final String localIp;

    // 网速差分状态
    private long lastRx = -1;
    private long lastTx = -1;
    private long lastSampleTime = -1;

    public DashboardLoader(OpenWrtApi api, String localIp) {
        this.api = api;
        this.localIp = localIp;
    }

    public void load(Listener listener) {
        final DashboardData data = new DashboardData();
        final AtomicInteger remaining = new AtomicInteger(8);
        final Runnable done = () -> {
            if (remaining.decrementAndGet() == 0) {
                // 网速须在回调前算好(卡片重建时直接取值)
                computeWanSpeed(data);
                listener.onData(data);
            }
        };

        // 默认路由要在算网速之前拿到:多拨/策略路由的固件上,光看接口 dump
        // 分不清哪个 wan_* 才是真正出口(SZOP 上 wan_LT 和 wan_YD 都声明了 0/0)。
        RouterApi.getDefaultRouteDevice(new ApiCallback<String>() {
            @Override
            public void onSuccess(String device) {
                data.wanDevice = device;
                done.run();
            }

            @Override
            public void onFailure(ApiError error) {
                done.run();
            }
        });

        RouterApi.getSystemInfo(new ApiCallback<RouterInfo>() {
            @Override
            public void onSuccess(RouterInfo info) {
                data.routerInfo = info;
                done.run();
            }

            @Override
            public void onFailure(ApiError error) {
                data.hadError = true;
                done.run();
            }
        });

        RouterApi.getNetworkInterfaces(new ApiCallback<List<NetworkInterfaceInfo>>() {
            @Override
            public void onSuccess(List<NetworkInterfaceInfo> result) {
                data.interfaces.addAll(result);
                done.run();
            }

            @Override
            public void onFailure(ApiError error) {
                done.run();
            }
        });

        RouterApi.getNetworkDevices(new ApiCallback<List<NetworkDevice>>() {
            @Override
            public void onSuccess(List<NetworkDevice> result) {
                data.networkDevices.addAll(result);
                done.run();
            }

            @Override
            public void onFailure(ApiError error) {
                done.run();
            }
        });

        new ConnectedDeviceLoader(api, localIp).load(devices -> {
            data.connectedDevices.addAll(devices);
            done.run();
        });

        RouterApi.getWiFiInfo(new ApiCallback<List<WiFiInfo>>() {
            @Override
            public void onSuccess(List<WiFiInfo> result) {
                data.wifi.addAll(result);
                done.run();
            }

            @Override
            public void onFailure(ApiError error) {
                done.run();
            }
        });

        RouterApi.getStorageInfo(new ApiCallback<List<StorageInfo>>() {
            @Override
            public void onSuccess(List<StorageInfo> result) {
                data.storage.addAll(result);
                done.run();
            }

            @Override
            public void onFailure(ApiError error) {
                done.run();
            }
        });

        RouterApi.getConnectionTracking(new ApiCallback<ConnectionTracking>() {
            @Override
            public void onSuccess(ConnectionTracking result) {
                data.conntrack = result;
                done.run();
            }

            @Override
            public void onFailure(ApiError error) {
                done.run();
            }
        });
    }

    /**
     * 选出代表外网的接口设备:优先 wan,其次 wwan*,再退回任一非 lan 的在线接口,
     * 用两次刷新间的累计字节差分算速率(与 iOS updateWanSpeed 一致)。
     */
    private void computeWanSpeed(DashboardData data) {
        String dev = wanDeviceName(data);
        if (dev == null) return;
        NetworkDevice device = null;
        for (NetworkDevice d : data.networkDevices) {
            if (d.name.equals(dev)) {
                device = d;
                break;
            }
        }
        if (device == null) return;
        long now = System.currentTimeMillis();
        long rx = device.stats.rxBytes;
        long tx = device.stats.txBytes;
        if (lastSampleTime > 0) {
            double dt = (now - lastSampleTime) / 1000.0;
            // 计数器可能因接口重启回绕,负差按 0 处理
            if (dt > 0.5) {
                data.wanDownSpeed = Math.max(0, (rx - lastRx) / dt);
                data.wanUpSpeed = Math.max(0, (tx - lastTx) / dt);
            }
        }
        lastRx = rx;
        lastTx = tx;
        lastSampleTime = now;
    }

    static String wanDeviceName(DashboardData data) {
        NetworkInterfaceInfo pick = pickWan(data, false);
        if (pick == null) return null;
        return pick.device != null && !pick.device.isEmpty() ? pick.device : null;
    }

    /** WAN IPv4(桌面小组件用) */
    public static String wanIp(DashboardData data) {
        NetworkInterfaceInfo pick = pickWan(data, true);
        return pick != null ? pick.ipv4 : null;
    }

    /**
     * 选出代表外网的逻辑接口。
     * <p>
     * 很多路由器并不存在名为 {@code wan} 的接口(常见的是 wan_YD / wan_LT / wan2 这类
     * 多拨或自定义命名),只匹配 "wan" 会整个首页取不到 WAN。这里按命名分层打分:
     * 精确 wan &gt; wan* / wwan* &gt; 任一在线的非 lan 接口,同层再优先有 IPv4、
     * 有真实上行协议(pppoe/static/dhcp 等)的那个。兜底一层会跳过 wireguard 等
     * 隧道接口,否则 VPN 接口会被误当成 WAN(既取不到 IP 也算不出网速)。
     */
    static NetworkInterfaceInfo pickWan(DashboardData data, boolean requireIpv4) {
        // 第一优先:内核 main 表默认路由落在哪个设备上,那个就是 WAN。
        // 多拨时 wan_YD / wan_YD_6 会共用同一个设备名,再挑其中有 IPv4 的那个。
        String routed = data.wanDevice;
        if (routed != null && !routed.isEmpty()) {
            NetworkInterfaceInfo fallback = null;
            for (NetworkInterfaceInfo i : data.interfaces) {
                if (!routed.equals(i.device)) continue;
                boolean hasIpv4 = isIpv4(i.ipv4);
                if (requireIpv4) {
                    if (hasIpv4) return i;
                } else if (i.up) {
                    return i;
                }
                if (fallback == null) fallback = i;
            }
            if (fallback != null) return fallback;
        }

        NetworkInterfaceInfo best = null;
        int bestScore = Integer.MIN_VALUE;
        for (NetworkInterfaceInfo i : data.interfaces) {
            int score = wanRank(i);
            if (score < 0) continue;
            boolean hasIpv4 = isIpv4(i.ipv4);
            if (requireIpv4 && !hasIpv4) continue;
            if (!requireIpv4 && (i.device == null || i.device.isEmpty())) continue;
            if (hasIpv4) score += 1;
            if (isUplinkProto(i.proto)) score += 1;
            if (score > bestScore) {
                bestScore = score;
                best = i;
            }
        }
        return best;
    }

    /** 有些固件把 IPv6 也塞进 ipv4-address,别当 WAN IPv4 显示出去。 */
    private static boolean isIpv4(String s) {
        return s != null && !s.isEmpty() && s.indexOf(':') < 0;
    }

    /** 命名分层;返回负数表示不作为 WAN 候选。 */
    private static int wanRank(NetworkInterfaceInfo i) {
        if (i == null || !i.up || i.name == null) return -1;
        String n = i.name;
        if ("wan".equals(n)) return 40;
        if (n.startsWith("wan") || n.startsWith("wwan")) return 30;
        if ("lan".equals(n) || "loopback".equals(n)) return -1;
        // 兜底:隧道/虚拟接口不是外网出口
        if (isTunnel(i)) return -1;
        return 10;
    }

    private static boolean isTunnel(NetworkInterfaceInfo i) {
        String proto = i.proto == null ? "" : i.proto.toLowerCase();
        if ("wireguard".equals(proto) || "ovpn".equals(proto) || "openvpn".equals(proto)
                || "wg".equals(proto)) {
            return true;
        }
        String n = i.name.toLowerCase();
        String dev = i.device == null ? "" : i.device.toLowerCase();
        return n.startsWith("wg") || dev.startsWith("wg") || dev.startsWith("tun")
                || dev.startsWith("tap") || dev.startsWith("zt") || dev.startsWith("dn4t");
    }

    /** 常见「真实上行」协议,用于同层候选之间排序。 */
    private static boolean isUplinkProto(String proto) {
        if (proto == null) return false;
        switch (proto.toLowerCase()) {
            case "pppoe":
            case "pppoa":
            case "ppp":
            case "static":
            case "dhcp":
            case "none":
            case "manual":
            case "qmi":
            case "mbim":
            case "ncm":
                return true;
            default:
                return false;
        }
    }
}
