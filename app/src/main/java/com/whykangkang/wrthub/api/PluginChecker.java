package com.whykangkang.wrthub.api;

import com.google.gson.JsonObject;

import java.util.HashMap;
import java.util.Map;

/**
 * 插件可用性检测,对应 iOS ServicesViewController 的 check*Availability 系列。
 *
 * 检测方式:
 *  - passwall / eqosplus / samba4 —— file.stat 看 /etc/init.d/&lt;name&gt; 在不在;
 *  - vsftpd —— 必须同时满足「init 脚本存在」与「uci 能读到配置」才算已装。
 *    只看 uci 会被孤儿配置骗过:SZOP 上 vsftpd 没装,但 /etc/config/vsftpd
 *    残留,旧逻辑会把 FTP 误判为可用。
 *
 * 结果带 30 秒节流缓存(iOS 服务页 viewWillAppear 的 checkInterval),
 * 避免来回切页每次都打一轮请求。
 */
public final class PluginChecker {

    /** 插件标识(init 脚本名);openclash/eqos/vnstat 已由 passwall/eqosplus/nlbwmon 替代 */
    public enum Plugin {
        PASSWALL("passwall"),
        EQOSPLUS("eqosplus"),
        SAMBA("samba4"),
        FTP("vsftpd"),
        FILEBROWSER("filebrowser"),
        NLBWMON("nlbwmon"),
        TTYD("ttyd"),
        /** 网络唤醒:etherwake 或 wol 有一个就行,不看 init 脚本 */
        WOL("wol");

        public final String initName;

        Plugin(String initName) {
            this.initName = initName;
        }
    }

    private static final long CACHE_TTL_MS = 30 * 1000;

    private static final Map<String, Boolean> cache = new HashMap<>();
    private static final Map<String, Long> cacheTime = new HashMap<>();

    private PluginChecker() {
    }

    /** 切换设备时清掉上一台的检测结果 */
    public static synchronized void clearCache() {
        cache.clear();
        cacheTime.clear();
    }

    /** 缓存命中(30s 内)时直接返回结果,否则返回 null 表示需要发起检测 */
    public static synchronized Boolean cached(Plugin plugin) {
        Long t = cacheTime.get(key(plugin));
        if (t == null || System.currentTimeMillis() - t > CACHE_TTL_MS) {
            return null;
        }
        return cache.get(key(plugin));
    }

    private static synchronized void put(Plugin plugin, boolean installed) {
        cache.put(key(plugin), installed);
        cacheTime.put(key(plugin), System.currentTimeMillis());
    }

    private static String key(Plugin plugin) {
        OpenWrtApi api = OpenWrtApi.getInstance();
        return api.getHost() + ":" + api.getPort() + "/" + plugin.name();
    }

    /**
     * 检测插件是否安装。命中 30s 缓存时同步回调;检测失败一律按「未安装」处理,
     * 与 iOS 行为一致(不把网络错误冒泡到服务页)。
     */
    public static void check(Plugin plugin, ApiCallback<Boolean> cb) {
        Boolean hit = cached(plugin);
        if (hit != null) {
            cb.onSuccess(hit);
            return;
        }
        OpenWrtApi api = OpenWrtApi.getInstance();
        if (!api.isConfigured()) {
            cb.onSuccess(false);
            return;
        }
        if (plugin == Plugin.WOL) {
            WolApi.checkTools(new ApiCallback<WolApi.Tools>() {
                @Override
                public void onSuccess(WolApi.Tools tools) {
                    put(plugin, tools.any());
                    cb.onSuccess(tools.any());
                }

                @Override
                public void onFailure(ApiError error) {
                    put(plugin, false);
                    cb.onSuccess(false);
                }
            });
            return;
        }
        if (plugin == Plugin.FTP) {
            // 双条件:光有 /etc/config/vsftpd 残留不算装,必须同时有 init 脚本
            api.checkInitScriptExists("vsftpd", new ApiCallback<Boolean>() {
                @Override
                public void onSuccess(Boolean hasInit) {
                    if (!Boolean.TRUE.equals(hasInit)) {
                        put(plugin, false);
                        cb.onSuccess(false);
                        return;
                    }
                    api.uciGetConfig("vsftpd", new ApiCallback<JsonObject>() {
                        @Override
                        public void onSuccess(JsonObject result) {
                            put(plugin, true);
                            cb.onSuccess(true);
                        }

                        @Override
                        public void onFailure(ApiError error) {
                            put(plugin, false);
                            cb.onSuccess(false);
                        }
                    });
                }

                @Override
                public void onFailure(ApiError error) {
                    put(plugin, false);
                    cb.onSuccess(false);
                }
            });
            return;
        }
        api.checkInitScriptExists(plugin.initName, new ApiCallback<Boolean>() {
            @Override
            public void onSuccess(Boolean installed) {
                put(plugin, installed);
                cb.onSuccess(installed);
            }

            @Override
            public void onFailure(ApiError error) {
                put(plugin, false);
                cb.onSuccess(false);
            }
        });
    }
}
