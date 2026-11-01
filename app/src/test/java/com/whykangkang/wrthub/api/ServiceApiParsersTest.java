package com.whykangkang.wrthub.api;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.whykangkang.wrthub.model.EqosplusDevice;

import org.junit.Test;

import java.util.List;

/** Samba / FTP / eqosplus / PassWall / arp-scan 的响应解析 */
public class ServiceApiParsersTest {

    private static JsonObject json(String s) {
        return JsonParser.parseString(s).getAsJsonObject();
    }

    @Test
    public void sambaParsesGlobalAndShares() {
        SambaApi.SambaConfig config = SambaApi.parse(json("{\"values\":{"
                + "\"samba\":{\".type\":\"samba\",\"workgroup\":\"WG\","
                + "  \"description\":\"NAS\",\"interface\":\"lan\"},"
                + "\"share1\":{\".type\":\"sambashare\",\"name\":\"Media\","
                + "  \"path\":\"/mnt/sda1\",\"read_only\":\"yes\",\"guest_ok\":\"yes\"}}}"));
        assertEquals("WG", config.workgroup);
        assertEquals("NAS", config.description);
        assertTrue(config.enabled);
        assertEquals("samba", config.globalSection);
        assertEquals(1, config.shares.size());
        assertEquals("Media", config.shares.get(0).displayName);
        assertTrue(config.shares.get(0).readOnly);
        assertTrue(config.shares.get(0).guestOk);
    }

    @Test
    public void sambaEmptyInterfaceMeansDisabled() {
        SambaApi.SambaConfig config = SambaApi.parse(json(
                "{\"values\":{\"samba\":{\".type\":\"samba\",\"interface\":\"\"}}}"));
        assertFalse(config.enabled);
    }

    @Test
    public void ftpParsesListenSectionAndUsers() {
        JsonObject response = json("{\"values\":{"
                + "\"listen\":{\".type\":\"listen\",\"port\":\"2121\",\"enable4\":\"1\"},"
                + "\"user1\":{\".type\":\"user\",\".name\":\"user1\","
                + "  \"username\":\"ftpuser\",\"home\":\"/home/ftp\"}}}");
        FtpApi.FtpConfig config = FtpApi.parseConfig(response);
        assertEquals("2121", config.port);
        assertTrue(config.enable4);

        List<FtpApi.FtpUser> users = FtpApi.parseUsers(response);
        assertEquals(1, users.size());
        assertEquals("ftpuser", users.get(0).username);
        assertEquals("/home/ftp", users.get(0).home);
    }

    @Test
    public void eqosplusParsesGlobalAndSortsDevicesNumerically() {
        EqosplusApi.EqosplusSettings settings = EqosplusApi.parse(json("{\"values\":{"
                + "\"cfg01\":{\".type\":\"eqosplus\",\"enabled\":\"0\","
                + "  \"download\":\"1000\",\"upload\":\"30\",\"ifname\":\"br-lan\"},"
                + "\"cfg02\":{\".type\":\"device\",\"mac\":\"192.168.10.10-192.168.10.200\","
                + "  \"download\":\"0.1\",\"upload\":\"0.1\",\"enable\":\"0\"},"
                + "\"cfg03\":{\".type\":\"device\",\"mac\":\"10.1.1.3\","
                + "  \"download\":\"1\",\"upload\":\"0.001\",\"enable\":\"1\",\"comment\":\"cam\"},"
                + "\"cfg04\":{\".type\":\"device\",\"download\":\"1\",\"upload\":\"1\"}}}"));

        assertFalse(settings.global.enabled);
        assertEquals("1000", settings.global.download);
        assertEquals("br-lan", settings.global.ifname);
        assertEquals("cfg01", settings.globalSection);
        // 没有 mac(地址)的坏数据段被跳过
        assertEquals(2, settings.devices.size());
        // 10.1.1.3 要排在 192.168.10.x 前面;小数上下行按字符串保留
        assertEquals("10.1.1.3", settings.devices.get(0).address);
        assertEquals("cam", settings.devices.get(0).displayName());
        assertEquals("0.001", settings.devices.get(0).upload);
        assertEquals("192.168.10.10-192.168.10.200", settings.devices.get(1).address);
        assertFalse(settings.devices.get(1).enabled);
    }

    @Test
    public void eqosplusDeviceDisplayNameFallsBackToAddress() {
        EqosplusDevice device = new EqosplusDevice();
        device.address = "10.0.0.5";
        assertEquals("10.0.0.5", device.displayName());
        device.comment = "  ";
        assertEquals("10.0.0.5", device.displayName());
    }

    @Test
    public void clashDelayParsesBothShapes() {
        assertEquals(Integer.valueOf(123),
                ClashDelayApi.parseDelay("junk before {\"delay\":123} junk after"));
        assertNull(ClashDelayApi.parseDelay("{\"message\":\"Timeout\"}"));
        assertNull(ClashDelayApi.parseDelay("not json"));
        assertNull(ClashDelayApi.parseDelay(null));
    }

    @Test
    public void clashDelayPathEncodesTarget() {
        String path = ClashDelayApi.delayPath("www.google.com");
        assertTrue(path.startsWith("/proxies/GLOBAL/delay?timeout=5000&url="));
        assertTrue(path.contains("https%3A%2F%2Fwww.google.com"));
    }

    @Test
    public void passwallParsesGlobalAndNodes() {
        PassWallApi.Status status = PassWallApi.parse(json("{\"values\":{"
                + "\"cfg013fd6\":{\".type\":\"global\",\"enabled\":\"0\",\"socks_enabled\":\"1\","
                + "  \"node\":\"S7yM1JX3\",\"node_socks_port\":\"1070\","
                + "  \"tcp_proxy_mode\":\"disable\",\"udp_proxy_mode\":\"disable\","
                + "  \"dns_shunt\":\"dnsmasq\"},"
                + "\"zJVKsfzr\":{\".type\":\"nodes\",\"remarks\":\"knsew-vless-ws\"},"
                + "\"S7yM1JX3\":{\".type\":\"nodes\",\"remarks\":\"emaxs\"}}}"));
        // enabled=0 且模式 disable 是「客户端关着」的正常状态,不是解析失败
        assertFalse(status.enabled);
        assertTrue(status.socksEnabled);
        assertEquals("cfg013fd6", status.globalSection);
        assertEquals("1070", status.socksPort);
        assertEquals("disable", status.tcpMode);
        assertEquals("emaxs", status.nodeRemarks);
        assertEquals(2, status.nodes.size());
    }

    @Test
    public void arpScanParsesDataLinesOnly() {
        String output = "Interface: br-lan, datalink type: EN10MB\n"
                + "Starting arp-scan 1.9.7\n"
                + "192.168.1.1\t00:11:22:33:44:55\tTP-Link\n"
                + "192.168.1.23\t3c:22:fb:aa:bb:cc\t(Unknown)\n"
                + "192.168.1.23\t3C:22:FB:AA:BB:CC\tDuplicate\n"
                + "\n2 packets received by filter";
        List<ArpScanApi.Entry> entries = ArpScanApi.parseOutput(output);
        assertEquals(2, entries.size());
        assertEquals("00:11:22:33:44:55".toUpperCase(), entries.get(0).mac);
        assertEquals("TP-Link", entries.get(0).vendor);
        // (Unknown) 视为没有厂商名;重复 MAC 只保留一条
        assertEquals("", entries.get(1).vendor);
    }

    @Test
    public void arpScanDetectsDeniedOutput() {
        assertTrue(ArpScanApi.looksDenied("arp-scan: Permission denied"));
        assertFalse(ArpScanApi.looksDenied("192.168.1.1\t00:11:22:33:44:55"));
    }
}
