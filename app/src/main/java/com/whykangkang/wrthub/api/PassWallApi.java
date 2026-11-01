package com.whykangkang.wrthub.api;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;

/**
 * PassWall 客户端(xiaorouji passwall v1)一期 API。
 *
 * 只做一期范围:状态展示 + 总开关 + 当前节点切换 + 重启。
 * 节点增删改、订阅更新、分流规则(shunt_rules)编辑是二期,暂不碰。
 *
 * 段结构(以 SZOP 实测为准,匿名段名因机而异,必须用 uciGetConfig 回传的键,
 * 不能写死 cfg013fd6):
 *  - type=global:总开关 enabled、SOCKS 开关 socks_enabled、当前节点 node、
 *    SOCKS 端口 node_socks_port、tcp_proxy_mode、udp_proxy_mode、dns_shunt;
 *  - type=nodes:一个节点一段,remarks 是节点备注名,密钥都在段里,App 只读 remarks。
 * 注意:enabled='0' 且 tcp/udp_proxy_mode='disable' 是「客户端关着」的正常状态,
 * 不是报错;SOCKS 可能仍开着(socks_enabled='1'),展示时两项分开写。
 */
public final class PassWallApi {

    public static final String CONFIG = "passwall";
    private static final String INIT = "passwall";

    public static final class Node {
        /** uci 段名(匿名段如 zJVKsfzr),写回 node 选项时用它 */
        public String id = "";
        public String remarks = "";

        public String displayName() {
            return remarks == null || remarks.trim().isEmpty() ? id : remarks.trim();
        }
    }

    public static final class Status {
        /** global 段的实际段名,写回时必须用它 */
        public String globalSection = "";
        public boolean enabled;
        public boolean socksEnabled;
        public String socksPort = "";
        public String node = "";
        public String nodeRemarks = "";
        public String tcpMode = "";
        public String udpMode = "";
        public String dnsShunt = "";
        public final List<Node> nodes = new ArrayList<>();
    }

    private PassWallApi() {
    }

    private static OpenWrtApi api() {
        return OpenWrtApi.getInstance();
    }

    public static void getStatus(ApiCallback<Status> cb) {
        api().uciGetConfig(CONFIG, new ApiCallback<JsonObject>() {
            @Override
            public void onSuccess(JsonObject result) {
                cb.onSuccess(parse(result));
            }

            @Override
            public void onFailure(ApiError error) {
                cb.onFailure(error);
            }
        });
    }

    static Status parse(JsonObject result) {
        Status out = new Status();
        JsonObject values = result.has("values") && result.get("values").isJsonObject()
                ? result.getAsJsonObject("values") : result;
        for (String key : values.keySet()) {
            JsonElement el = values.get(key);
            if (!el.isJsonObject()) continue;
            JsonObject sec = el.getAsJsonObject();
            String type = str(sec, ".type", "");
            if ("global".equals(type)) {
                out.globalSection = key;
                out.enabled = uciBool(sec, "enabled", false);
                out.socksEnabled = uciBool(sec, "socks_enabled", false);
                out.socksPort = str(sec, "node_socks_port", "");
                out.node = str(sec, "node", "");
                out.tcpMode = str(sec, "tcp_proxy_mode", "");
                out.udpMode = str(sec, "udp_proxy_mode", "");
                out.dnsShunt = str(sec, "dns_shunt", "");
            } else if ("nodes".equals(type)) {
                Node n = new Node();
                n.id = key;
                n.remarks = str(sec, "remarks", "");
                out.nodes.add(n);
            }
        }
        for (Node n : out.nodes) {
            if (n.id.equals(out.node)) {
                out.nodeRemarks = n.displayName();
                break;
            }
        }
        return out;
    }

    private static String str(JsonObject o, String key, String def) {
        JsonElement e = o.get(key);
        return e != null && !e.isJsonNull() && e.isJsonPrimitive() ? e.getAsString() : def;
    }

    /** uci 的值一律是字符串,"1"/"true"/"on"/"yes"/"enabled" 都算真 */
    static boolean uciBool(JsonObject o, String key, boolean def) {
        JsonElement e = o.get(key);
        if (e == null || e.isJsonNull() || !e.isJsonPrimitive()) return def;
        String s = e.getAsString().toLowerCase();
        return s.equals("1") || s.equals("true") || s.equals("on")
                || s.equals("yes") || s.equals("enabled");
    }

    public static void setEnabled(boolean enabled, String globalSection, ApiCallback<Boolean> cb) {
        JsonObject values = new JsonObject();
        values.addProperty("enabled", enabled ? "1" : "0");
        writeGlobal(globalSection, values, enabled, cb);
    }

    public static void setNode(String nodeId, String globalSection, ApiCallback<Boolean> cb) {
        JsonObject values = new JsonObject();
        values.addProperty("node", nodeId);
        writeGlobal(globalSection, values, null, cb);
    }

    public static void restart(ApiCallback<Boolean> cb) {
        api().bestEffortInitAction(INIT, "restart", () -> cb.onSuccess(true));
    }

    private static void writeGlobal(String globalSection, JsonObject values,
                                    Boolean enable, ApiCallback<Boolean> cb) {
        if (globalSection == null || globalSection.isEmpty()) {
            cb.onFailure(new ApiError(ApiError.Type.INVALID_RESPONSE, "缺少 global 段名"));
            return;
        }
        api().uciSet(CONFIG, globalSection, values, new ApiCallback<JsonObject>() {
            @Override
            public void onSuccess(JsonObject result) {
                api().uciApplyOrCommit(CONFIG, new ApiCallback<JsonObject>() {
                    @Override
                    public void onSuccess(JsonObject r) {
                        Runnable finish = () -> cb.onSuccess(true);
                        if (Boolean.TRUE.equals(enable)) {
                            api().bestEffortInitAction(INIT, "enable",
                                    () -> api().bestEffortInitAction(INIT, "restart", finish));
                        } else {
                            api().bestEffortInitAction(INIT, "restart", finish);
                        }
                    }

                    @Override
                    public void onFailure(ApiError error) {
                        cb.onFailure(error);
                    }
                });
            }

            @Override
            public void onFailure(ApiError error) {
                cb.onFailure(error);
            }
        });
    }
}
