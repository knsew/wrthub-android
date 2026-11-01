package com.whykangkang.wrthub.model;

/**
 * eqosplus 全局设置,对应 config eqosplus 段。
 * download/upload 是整条 WAN 的总带宽(Mbit/s,字符串保留小数),
 * ifname 是限速绑定的接口(如 br-lan),App 只展示不改。
 */
public class EqosplusGlobal {

    public boolean enabled;
    /** Mbit/s,字符串形式保留小数 */
    public String download;
    /** Mbit/s,字符串形式保留小数 */
    public String upload;
    public String ifname;

    public EqosplusGlobal(boolean enabled, String download, String upload, String ifname) {
        this.enabled = enabled;
        this.download = download;
        this.upload = upload;
        this.ifname = ifname;
    }

    public static EqosplusGlobal defaults() {
        return new EqosplusGlobal(false, "100", "20", "br-lan");
    }
}
