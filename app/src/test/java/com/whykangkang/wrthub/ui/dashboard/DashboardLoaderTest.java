package com.whykangkang.wrthub.ui.dashboard;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import com.whykangkang.wrthub.model.NetworkInterfaceInfo;

import org.junit.Test;

public class DashboardLoaderTest {

    private static NetworkInterfaceInfo iface(String name, String device, String proto,
                                              boolean up, String ipv4) {
        NetworkInterfaceInfo i = new NetworkInterfaceInfo();
        i.name = name;
        i.device = device;
        i.proto = proto;
        i.up = up;
        i.ipv4 = ipv4;
        return i;
    }

    private static DashboardData szop() {
        DashboardData d = new DashboardData();
        d.interfaces.add(iface("WGSJ", "WGSJ", "wireguard", true, "10.10.10.1"));
        d.interfaces.add(iface("lan", "br-lan", "static", true, "10.1.1.238"));
        d.interfaces.add(iface("loopback", "lo", "static", true, "127.0.0.1"));
        d.interfaces.add(iface("wan_LT", "pppoe-wan_LT", "pppoe", true, "153.37.254.22"));
        d.interfaces.add(iface("wan_YD", "pppoe-wan_YD", "pppoe", true, "100.65.235.220"));
        d.interfaces.add(iface("wan_YD_6", "pppoe-wan_YD", "dhcpv6", true,
                "2409:8a20:4807:2ea4:a8a5:92e1:ba09:432d"));
        return d;
    }

    @Test
    public void picksDefaultRouteDeviceWhenKnown() {
        DashboardData d = szop();
        d.wanDevice = "pppoe-wan_YD";
        assertEquals("pppoe-wan_YD", DashboardLoader.wanDeviceName(d));
        assertEquals("100.65.235.220", DashboardLoader.wanIp(d));
    }

    @Test
    public void routeDeviceWinsEvenWhenListedLate() {
        DashboardData d = szop();
        d.wanDevice = "pppoe-wan_LT";
        assertEquals("pppoe-wan_LT", DashboardLoader.wanDeviceName(d));
        assertEquals("153.37.254.22", DashboardLoader.wanIp(d));
    }

    @Test
    public void fallsBackToNamingWhenRouteProbeDenied() {
        DashboardData d = szop();
        d.wanDevice = null;
        assertEquals("pppoe-wan_LT", DashboardLoader.wanDeviceName(d));
        assertEquals("153.37.254.22", DashboardLoader.wanIp(d));
    }

    @Test
    public void neverPicksWireguardAsWan() {
        DashboardData d = szop();
        d.wanDevice = null;
        for (NetworkInterfaceInfo i : d.interfaces) {
            if (i.name.startsWith("wan")) {
                i.up = false;
            }
        }
        assertNull("wireguard cannot be WAN", DashboardLoader.pickWan(d, false));
        assertNull(DashboardLoader.wanIp(d));
    }

    @Test
    public void plainWanNameStillWins() {
        DashboardData d = new DashboardData();
        d.interfaces.add(iface("lan", "br-lan", "static", true, "192.168.1.1"));
        d.interfaces.add(iface("wan", "eth1", "dhcp", true, "192.168.0.9"));
        assertEquals("eth1", DashboardLoader.wanDeviceName(d));
        assertEquals("192.168.0.9", DashboardLoader.wanIp(d));
    }

    @Test
    public void routeDeviceBeatsExactWanName() {
        DashboardData d = new DashboardData();
        d.interfaces.add(iface("wan", "eth1", "dhcp", true, "10.0.0.2"));
        d.interfaces.add(iface("wan2", "eth2", "pppoe", true, "10.0.1.2"));
        d.wanDevice = "eth2";
        assertEquals("eth2", DashboardLoader.wanDeviceName(d));
        assertEquals("10.0.1.2", DashboardLoader.wanIp(d));
    }

    @Test
    public void ignoresIpv6AddressForWanIp() {
        DashboardData d = new DashboardData();
        d.interfaces.add(iface("wan", "eth1", "dhcp", true, "2001:db8::1"));
        assertNull(DashboardLoader.wanIp(d));
    }

    @Test
    public void emptyWhenNothingUp() {
        DashboardData d = new DashboardData();
        d.interfaces.add(iface("wan", "eth1", "dhcp", false, "10.0.0.2"));
        assertNull(DashboardLoader.wanDeviceName(d));
        assertNull(DashboardLoader.wanIp(d));
    }

    @Test
    public void emptyDataIsSafe() {
        DashboardData d = new DashboardData();
        assertNull(DashboardLoader.wanDeviceName(d));
        assertNull(DashboardLoader.wanIp(d));
    }
}
