package com.whykangkang.wrthub.api;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.util.List;

/** nlbwmon 库文件记录格式解析:40B 头 + 72B 记录,与路由器端聚合脚本同一布局 */
public class NlbwmonApiTest {

    private static byte[] record(int family, int proto, byte[] mac, byte[] ipStored,
                                 long conns, long outPkts, long outBytes,
                                 long inPkts, long inBytes) {
        ByteBuffer b = ByteBuffer.allocate(72);
        b.put((byte) family);
        b.put((byte) proto);
        b.putShort((short) 443);
        b.putInt(0);
        b.put(mac);
        b.putShort((short) 0);
        byte[] addr = new byte[16];
        System.arraycopy(ipStored, 0, addr, 0, 4);
        b.put(addr);
        b.putLong(conns);
        b.putLong(outPkts);
        b.putLong(outBytes);
        b.putLong(inPkts);
        b.putLong(inBytes);
        return b.array();
    }

    private static byte[] db(byte[]... records) {
        ByteBuffer b = ByteBuffer.allocate(40 + 72 * records.length);
        b.put((byte) 'n');
        b.put((byte) 'l');
        b.put((byte) 'b');
        b.put((byte) 'm');
        b.putInt(records.length);
        b.putInt(0);
        b.put(new byte[28]);
        for (byte[] r : records) b.put(r);
        return b.array();
    }

    @Test
    public void totalRecordWinsOverServiceRecordsAndIpIsLittleEndian() throws Exception {
        // 主机 A:合计记录(proto 0) + 一条分服务记录,合计优先,分服务不重复计
        byte[] aTotal = record(2, 0,
                new byte[]{0x00, 0x11, 0x22, 0x33, 0x44, 0x55},
                new byte[]{5, 1, 1, 10},
                100, 10, 1000, 20, 2000);
        byte[] aService = record(2, 6,
                new byte[]{0x00, 0x11, 0x22, 0x33, 0x44, 0x55},
                new byte[]{5, 1, 1, 10},
                999, 999, 99999, 999, 99999);
        // 主机 B:只有分服务记录,按原值加总
        byte[] bService = record(2, 17,
                new byte[]{(byte) 0xAA, (byte) 0xBB, (byte) 0xCC,
                        (byte) 0xDD, (byte) 0xEE, (byte) 0xFF},
                new byte[]{9, 1, (byte) 168, (byte) 192},
                7, 1, 58, 1, 106);
        List<NlbwmonApi.Host> hosts = NlbwmonApi.parseDb(db(aTotal, aService, bService));
        assertEquals(2, hosts.size());
        // 总流量倒序:主机 A(3000)在主机 B(164)前面
        NlbwmonApi.Host a = hosts.get(0);
        assertEquals("10.1.1.5", a.ip);
        assertEquals("00:11:22:33:44:55", a.mac);
        assertEquals(100, a.conns);
        assertEquals(1000, a.upBytes);
        assertEquals(2000, a.downBytes);
        NlbwmonApi.Host bHost = hosts.get(1);
        assertEquals("192.168.1.9", bHost.ip);
        assertEquals(58, bHost.upBytes);
        assertEquals(106, bHost.downBytes);
    }

    @Test
    public void badMagicIsRejected() {
        byte[] bad = db();
        bad[0] = 'x';
        try {
            NlbwmonApi.parseDb(bad);
            fail("应拒绝非 nlbm 文件");
        } catch (Exception expected) {
            // 预期
        }
    }
}
