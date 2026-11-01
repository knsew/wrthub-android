package com.whykangkang.wrthub.api;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * nlbwmon 流量监控,替代已不在 SZOP 上的 vnstat。
 *
 * 关键:不要走 nlbw 客户端。SZOP 这台 build 上 nlbw -c list|json|csv|show
 * 一律 Error while processing command: Bad file descriptor(socket dump 路径不通),
 * nlbwmon-action periods 也返回空。所以直接解析库文件。
 *
 * 库格式(SZOP 上三个文件精确校验:40 + entries*72 == 文件大小):
 *  文件头 40B:magic "nlbm" | entries u32be | timestamp u32be | interval + 保留
 *  记录 72B:family u8 | proto u8 | dst_port u16be | 保留 4B | src_mac 6B | 保留 2B |
 *          src_addr 16B(IPv4 = 前 4 字节小端) | count u64be | out_pkts u64be |
 *          out_bytes u64be | in_pkts u64be | in_bytes u64be
 *  方向约定:out = 上行(设备发出),in = 下行(设备收到);proto=0 是主机合计记录,
 *  优先用它,缺失时才把该主机的分服务记录加总(避免合计与分服务重复计算)。
 *
 * 取数方式:路由器上用 python3 聚合(只回传每台设备一行 JSON,避开 file.exec
 * 的输出上限),库文件按修改时间选最新——不按手机时钟,因为 SZOP 的系统时钟
 * 比实际快一年多,文件名里的日期不可信。活动库在 /usr/share/nlbwmon/db/,
 * 归档在 uci 的 database_directory 里,两处都找。
 */
public final class NlbwmonApi {

    public static final String CONFIG = "nlbwmon";
    /** 活动库所在目录(SZOP 实测:当前月库写在这里,归档才进 database_directory) */
    private static final String ACTIVE_DIR = "/usr/share/nlbwmon/db";

    public static final class Host {
        public String mac = "";
        public String ip = "";
        public long conns;
        public long upBytes;
        public long upPkts;
        public long downBytes;
        public long downPkts;

        public long total() {
            return upBytes + downBytes;
        }
    }

    public static final class Snapshot {
        public String dbFile = "";
        public final List<Host> hosts = new ArrayList<>();
        public long totalUp;
        public long totalDown;
        public int hostCount;
    }

    /**
     * 路由器端聚合脚本:与 parseDb 同一套记录布局,改一处要同步另一处。
     * 参数:sys.argv[1] 活动库目录,sys.argv[2] uci 的 database_directory。
     */
    private static final String SCRIPT =
            "import sys, os, glob, struct, json\n"
            + "cands = []\n"
            + "for d in sys.argv[1:]:\n"
            + "    cands += glob.glob(os.path.join(d, '*.db'))\n"
            + "if not cands:\n"
            + "    print(json.dumps({'error': 'no_db'}))\n"
            + "    sys.exit(0)\n"
            + "path = max(cands, key=os.path.getmtime)\n"
            + "data = open(path, 'rb').read()\n"
            + "if len(data) < 40 or data[0:4] != b'nlbm':\n"
            + "    print(json.dumps({'error': 'bad_magic'}))\n"
            + "    sys.exit(0)\n"
            + "entries = struct.unpack('>I', data[4:8])[0]\n"
            + "tot, svc = {}, {}\n"
            + "for i in range(entries):\n"
            + "    off = 40 + i * 72\n"
            + "    if off + 72 > len(data):\n"
            + "        break\n"
            + "    fam, proto = data[off], data[off + 1]\n"
            + "    if fam != 2:\n"
            + "        continue\n"
            + "    mac = ':'.join('%02x' % b for b in data[off + 8:off + 14])\n"
            + "    ipb = data[off + 16:off + 20]\n"
            + "    ip = '%d.%d.%d.%d' % (ipb[3], ipb[2], ipb[1], ipb[0])\n"
            + "    conns, out_pkts, out_bytes, in_pkts, in_bytes = struct.unpack('>5Q', data[off + 32:off + 72])\n"
            + "    key = mac + '|' + ip\n"
            + "    rec = {'mac': mac, 'ip': ip, 'conns': conns, 'up_bytes': out_bytes, 'up_pkts': out_pkts, 'down_bytes': in_bytes, 'down_pkts': in_pkts}\n"
            + "    if proto == 0:\n"
            + "        tot[key] = rec\n"
            + "    else:\n"
            + "        s = svc.setdefault(key, {'mac': mac, 'ip': ip, 'conns': 0, 'up_bytes': 0, 'up_pkts': 0, 'down_bytes': 0, 'down_pkts': 0})\n"
            + "        s['conns'] += conns; s['up_bytes'] += out_bytes; s['up_pkts'] += out_pkts; s['down_bytes'] += in_bytes; s['down_pkts'] += in_pkts\n"
            + "hosts = [tot[k] if k in tot else svc[k] for k in set(tot) | set(svc)]\n"
            + "hosts.sort(key=lambda h: h['up_bytes'] + h['down_bytes'], reverse=True)\n"
            + "total_up = sum(h['up_bytes'] for h in hosts)\n"
            + "total_down = sum(h['down_bytes'] for h in hosts)\n"
            + "print(json.dumps({'db': os.path.basename(path), 'hosts': hosts[:50], 'total_up': total_up, 'total_down': total_down, 'host_count': len(hosts)}))\n";

    private NlbwmonApi() {
    }

    private static OpenWrtApi api() {
        return OpenWrtApi.getInstance();
    }

    public static void getSnapshot(ApiCallback<Snapshot> cb) {
        api().uciGetConfig(CONFIG, new ApiCallback<JsonObject>() {
            @Override
            public void onSuccess(JsonObject result) {
                String dir = databaseDirectory(result);
                run(dir, cb);
            }

            @Override
            public void onFailure(ApiError error) {
                // uci 读不到也不直接失败:活动库目录是固定已知的,照样能取数
                run(ACTIVE_DIR, cb);
            }
        });
    }

    private static void run(String databaseDirectory, ApiCallback<Snapshot> cb) {
        api().fileExec("python3", new String[]{"-c", SCRIPT, ACTIVE_DIR, databaseDirectory},
                30, new ApiCallback<JsonObject>() {
                    @Override
                    public void onSuccess(JsonObject result) {
                        String stdout = result.has("stdout") && !result.get("stdout").isJsonNull()
                                ? result.get("stdout").getAsString() : "";
                        try {
                            cb.onSuccess(parseJson(stdout));
                        } catch (Exception e) {
                            cb.onFailure(new ApiError(ApiError.Type.INVALID_RESPONSE,
                                    "nlbwmon 数据解析失败"));
                        }
                    }

                    @Override
                    public void onFailure(ApiError error) {
                        cb.onFailure(error);
                    }
                });
    }

    static String databaseDirectory(JsonObject result) {
        JsonObject values = result.has("values") && result.get("values").isJsonObject()
                ? result.getAsJsonObject("values") : result;
        for (String key : values.keySet()) {
            JsonElement el = values.get(key);
            if (!el.isJsonObject()) continue;
            JsonObject sec = el.getAsJsonObject();
            if ("nlbwmon".equals(str(sec, ".type", ""))) {
                String dir = str(sec, "database_directory", "");
                if (!dir.isEmpty()) return dir;
            }
        }
        return ACTIVE_DIR;
    }

    static Snapshot parseJson(String stdout) throws Exception {
        JsonObject root = JsonParser.parseString(stdout.trim()).getAsJsonObject();
        if (root.has("error")) {
            throw new IllegalStateException(root.get("error").getAsString());
        }
        Snapshot out = new Snapshot();
        out.dbFile = root.has("db") ? root.get("db").getAsString() : "";
        out.totalUp = root.has("total_up") ? root.get("total_up").getAsLong() : 0;
        out.totalDown = root.has("total_down") ? root.get("total_down").getAsLong() : 0;
        out.hostCount = root.has("host_count") ? root.get("host_count").getAsInt() : 0;
        if (root.has("hosts") && root.get("hosts").isJsonArray()) {
            JsonArray arr = root.getAsJsonArray("hosts");
            for (JsonElement el : arr) {
                if (!el.isJsonObject()) continue;
                JsonObject h = el.getAsJsonObject();
                Host host = new Host();
                host.mac = str(h, "mac", "");
                host.ip = str(h, "ip", "");
                host.conns = lng(h, "conns");
                host.upBytes = lng(h, "up_bytes");
                host.upPkts = lng(h, "up_pkts");
                host.downBytes = lng(h, "down_bytes");
                host.downPkts = lng(h, "down_pkts");
                out.hosts.add(host);
            }
        }
        return out;
    }

    /**
     * 纯 Java 版库解析,与路由器端脚本同一布局,供单测校验记录格式。
     * 返回按总流量倒序的主机列表(proto=0 合计优先,缺失时分服务加总)。
     */
    static List<Host> parseDb(byte[] data) throws IOException {
        if (data == null || data.length < 40
                || data[0] != 'n' || data[1] != 'l' || data[2] != 'b' || data[3] != 'm') {
            throw new IOException("不是 nlbwmon 库文件");
        }
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
        in.skipBytes(4);
        int entries = in.readInt();
        Map<String, Host> totals = new HashMap<>();
        Map<String, Host> summed = new HashMap<>();
        for (int i = 0; i < entries; i++) {
            if (in.available() < 72) break;
            byte[] rec = new byte[72];
            in.readFully(rec);
            int family = rec[0] & 0xFF;
            int proto = rec[1] & 0xFF;
            if (family != 2) continue;
            StringBuilder mac = new StringBuilder();
            for (int j = 0; j < 6; j++) {
                if (j > 0) mac.append(':');
                mac.append(String.format("%02x", rec[8 + j]));
            }
            // IPv4 前 4 字节是小端:存的字节序与点分表示相反
            String ip = (rec[19] & 0xFF) + "." + (rec[18] & 0xFF) + "."
                    + (rec[17] & 0xFF) + "." + (rec[16] & 0xFF);
            long conns = u64be(rec, 32);
            long outPkts = u64be(rec, 40);
            long outBytes = u64be(rec, 48);
            long inPkts = u64be(rec, 56);
            long inBytes = u64be(rec, 64);
            String key = mac + "|" + ip;
            if (proto == 0) {
                Host h = new Host();
                h.mac = mac.toString();
                h.ip = ip;
                h.conns = conns;
                h.upPkts = outPkts;
                h.upBytes = outBytes;
                h.downPkts = inPkts;
                h.downBytes = inBytes;
                totals.put(key, h);
            } else {
                Host h = summed.get(key);
                if (h == null) {
                    h = new Host();
                    h.mac = mac.toString();
                    h.ip = ip;
                    summed.put(key, h);
                }
                h.conns += conns;
                h.upPkts += outPkts;
                h.upBytes += outBytes;
                h.downPkts += inPkts;
                h.downBytes += inBytes;
            }
        }
        List<Host> out = new ArrayList<>();
        for (String key : totals.keySet()) out.add(totals.get(key));
        for (String key : summed.keySet()) {
            if (!totals.containsKey(key)) out.add(summed.get(key));
        }
        Collections.sort(out, (a, b) -> Long.compare(b.total(), a.total()));
        return out;
    }

    private static long u64be(byte[] b, int off) {
        long v = 0;
        for (int i = 0; i < 8; i++) {
            v = (v << 8) | (b[off + i] & 0xFF);
        }
        return v;
    }

    private static String str(JsonObject o, String key, String def) {
        JsonElement e = o.get(key);
        return e != null && !e.isJsonNull() && e.isJsonPrimitive() ? e.getAsString() : def;
    }

    private static long lng(JsonObject o, String key) {
        try {
            JsonElement e = o.get(key);
            return e != null && !e.isJsonNull() && e.isJsonPrimitive() ? e.getAsLong() : 0;
        } catch (Exception e) {
            return 0;
        }
    }
}
