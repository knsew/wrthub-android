package com.whykangkang.wrthub.api;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.whykangkang.wrthub.model.EqosplusDevice;
import com.whykangkang.wrthub.model.EqosplusGlobal;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 设备限速(luci-app-eqosplus)API,替代已不在 SZOP 上的 luci-app-eqos。
 *
 * 读写都走 uci + init.d 重启:改完 uci 必须重启 eqosplus 重建 qdisc 才生效,
 * 只 apply 不重启时新限速不会落到队列上(SZOP 实测口径)。
 * 生效链路走 uciApplyOrCommit(ACL 只放 apply 时不算失败),
 * 随后 bestEffortInitAction(eqosplus, restart)兜底。
 */
public final class EqosplusApi {

    public static final String CONFIG = "eqosplus";
    private static final String INIT = "eqosplus";

    /** 全局设置 + 设备列表 */
    public static final class EqosplusSettings {
        public EqosplusGlobal global = EqosplusGlobal.defaults();
        /** global 段的实际段名,写回时必须用它 */
        public String globalSection = "";
        public final List<EqosplusDevice> devices = new ArrayList<>();
    }

    private EqosplusApi() {
    }

    private static OpenWrtApi api() {
        return OpenWrtApi.getInstance();
    }

    public static void getSettings(ApiCallback<EqosplusSettings> cb) {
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

    static EqosplusSettings parse(JsonObject result) {
        EqosplusSettings out = new EqosplusSettings();
        JsonObject values = result.has("values") && result.get("values").isJsonObject()
                ? result.getAsJsonObject("values") : result;
        for (String key : values.keySet()) {
            JsonElement el = values.get(key);
            if (!el.isJsonObject()) continue;
            JsonObject sec = el.getAsJsonObject();
            String type = str(sec, ".type", "");
            if ("eqosplus".equals(type)) {
                out.globalSection = key;
                out.global = new EqosplusGlobal(
                        uciBool(sec, "enabled", false),
                        str(sec, "download", EqosplusGlobal.defaults().download),
                        str(sec, "upload", EqosplusGlobal.defaults().upload),
                        str(sec, "ifname", ""));
            } else if ("device".equals(type)) {
                // mac 字段实际是 IP 或 IP 区间,没有它规则无法匹配,跳过坏数据
                String address = str(sec, "mac", "");
                if (address.isEmpty()) continue;
                EqosplusDevice d = new EqosplusDevice();
                d.section = key;
                d.enabled = uciBool(sec, "enable", true);
                d.address = address;
                d.download = str(sec, "download", "");
                d.upload = str(sec, "upload", "");
                d.timestart = str(sec, "timestart", "");
                d.timeend = str(sec, "timeend", "");
                d.week = str(sec, "week", "");
                d.comment = str(sec, "comment", "");
                out.devices.add(d);
            }
        }
        // 按地址首 IP 数值比较,避免 .10 排在 .9 前面
        Collections.sort(out.devices,
                (a, b) -> EqosplusDevice.compareAddress(a.address, b.address));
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

    public static void saveGlobal(EqosplusGlobal global, String globalSection,
                                  ApiCallback<Boolean> cb) {
        if (globalSection == null || globalSection.isEmpty()) {
            cb.onFailure(new ApiError(ApiError.Type.INVALID_RESPONSE, "缺少 global 段名"));
            return;
        }
        JsonObject values = new JsonObject();
        values.addProperty("enabled", global.enabled ? "1" : "0");
        values.addProperty("download", global.download);
        values.addProperty("upload", global.upload);
        api().uciSet(CONFIG, globalSection, values, new ApiCallback<JsonObject>() {
            @Override
            public void onSuccess(JsonObject result) {
                apply(global.enabled, cb);
            }

            @Override
            public void onFailure(ApiError error) {
                cb.onFailure(error);
            }
        });
    }

    /** 新增限速设备,成功后回传 uci 生成的段名;时段窗口不填,走插件默认值 */
    public static void addDevice(EqosplusDevice device, ApiCallback<String> cb) {
        api().uciAdd(CONFIG, "device", null, deviceValues(device),
                new ApiCallback<JsonObject>() {
                    @Override
                    public void onSuccess(JsonObject result) {
                        String section = result.has("section")
                                ? result.get("section").getAsString() : "";
                        apply(null, new ApiCallback<Boolean>() {
                            @Override
                            public void onSuccess(Boolean ok) {
                                cb.onSuccess(section);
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

    public static void updateDevice(EqosplusDevice device, ApiCallback<Boolean> cb) {
        if (device.section == null || device.section.isEmpty()) {
            cb.onFailure(new ApiError(ApiError.Type.INVALID_RESPONSE, "缺少配置段名"));
            return;
        }
        api().uciSet(CONFIG, device.section, deviceValues(device),
                new ApiCallback<JsonObject>() {
                    @Override
                    public void onSuccess(JsonObject result) {
                        apply(null, cb);
                    }

                    @Override
                    public void onFailure(ApiError error) {
                        cb.onFailure(error);
                    }
                });
    }

    public static void deleteDevice(String section, ApiCallback<Boolean> cb) {
        api().uciDelete(CONFIG, section, null, new ApiCallback<JsonObject>() {
            @Override
            public void onSuccess(JsonObject result) {
                apply(null, cb);
            }

            @Override
            public void onFailure(ApiError error) {
                cb.onFailure(error);
            }
        });
    }

    private static JsonObject deviceValues(EqosplusDevice d) {
        JsonObject v = new JsonObject();
        // 每条规则自己也有启用开关,必须显式写回,
        // 否则会把用户在网页端停用的条目悄悄改成启用
        v.addProperty("enable", d.enabled ? "1" : "0");
        v.addProperty("mac", d.address);
        v.addProperty("download", d.download);
        v.addProperty("upload", d.upload);
        v.addProperty("comment", d.comment == null ? "" : d.comment);
        // 时段窗口一期不编辑,编辑时原样写回,新建时空着走插件默认值
        if (d.timestart != null && !d.timestart.isEmpty()) {
            v.addProperty("timestart", d.timestart);
        }
        if (d.timeend != null && !d.timeend.isEmpty()) {
            v.addProperty("timeend", d.timeend);
        }
        if (d.week != null && !d.week.isEmpty()) {
            v.addProperty("week", d.week);
        }
        return v;
    }

    /**
     * apply 让配置落盘,随后重启 eqosplus 重建 qdisc 才真正生效。
     * init 动作被 ACL 拒属正常,不算失败(bestEffort)。
     */
    private static void apply(Boolean enable, ApiCallback<Boolean> cb) {
        api().uciApplyOrCommit(CONFIG, new ApiCallback<JsonObject>() {
            @Override
            public void onSuccess(JsonObject result) {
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
}
