package com.whykangkang.wrthub.model;

/**
 * eqosplus 单条限速规则,对应 luci-app-eqosplus 的 config device 段。
 *
 * 三个坑(以 SZOP 实测为准,不要按字段名望文生义):
 *  - 字段名叫 mac,实际存的是 IP 或 IP 区间(如 192.168.10.10-192.168.10.200),
 *    UI 标签必须写「IP / IP 段」,不能写 MAC;
 *  - download/upload 单位 Mbit/s,允许小数(如 0.001),必须按字符串存取,
 *    转 int 会把 0.001 吞成 0;
 *  - timestart/timeend/week 是时段窗口,App 一期不做时间编辑,编辑时原样写回。
 */
public class EqosplusDevice {

    /** uci 段名(匿名段如 cfg0392bd)。新建时为空,写入后由路由器回填。 */
    public String section = "";
    /** 每条规则自己的启用开关(网页端可单独停用而不删除) */
    public boolean enabled = true;
    /** uci 里的 mac 字段:单个 IP 或 IP 区间 */
    public String address = "";
    /** Mbit/s,字符串形式保留小数 */
    public String download = "";
    /** Mbit/s,字符串形式保留小数 */
    public String upload = "";
    public String timestart = "";
    public String timeend = "";
    public String week = "";
    public String comment = "";

    /** 列表主标题:有备注用备注,否则用地址 */
    public String displayName() {
        return comment == null || comment.trim().isEmpty() ? address : comment.trim();
    }

    /** 排序用地址的首 IP 做数值比较,避免 .10 排在 .9 前面 */
    public static int compareAddress(String a, String b) {
        String[] pa = firstIp(a).split("\\.");
        String[] pb = firstIp(b).split("\\.");
        int n = Math.min(pa.length, pb.length);
        for (int i = 0; i < n; i++) {
            int va = parse(pa[i]);
            int vb = parse(pb[i]);
            if (va != vb) return Integer.compare(va, vb);
        }
        return Integer.compare(pa.length, pb.length);
    }

    static String firstIp(String s) {
        if (s == null) return "";
        int dash = s.indexOf('-');
        return dash >= 0 ? s.substring(0, dash).trim() : s.trim();
    }

    private static int parse(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
