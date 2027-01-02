package com.xpeng.mengcong;

import android.util.Base64;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.InputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.spec.PKCS8EncodedKeySpec;

import javax.crypto.Cipher;
import java.util.zip.CRC32;

/**
 * App 内自带的极简 ADB 客户端（参照鹏友助手 XPHelper 的做法）：
 * 直接对本机 127.0.0.1 的 adbd（小鹏车机无线调试端口 5050 / 5555）讲 ADB 协议，
 * 用内置的一把 RSA 私钥过 adbd 的签名认证。首次连接车机会像连电脑 adb 一样弹
 * 「允许调试吗？」，车主点一次「允许」后这把钥匙就被车机记住，以后 App 自己就能发 shell 命令。
 * 用来在 App 内执行 am start 拉起系统安装器（车机只有走 adb 才能安装第三方 APK）。
 */
public final class AdbShell {

    /** 内置 RSA 私钥（PKCS#8，Base64），只用于本机 adb 认证，公钥名 mengcong@car */
    private static final String PRIV_B64 =
            "MIIEvQIBADANBgkqhkiG9w0BAQEFAASCBKcwggSjAgEAAoIBAQC7aqqSN9Y11qWq"
            + "It/kV/WZJs3UpwGn52T6cZesNKd8MPJHg54c/S95AjniZ3cdtcvgGjxAlqmVrB06"
            + "RtiOHNeAFdQyY8cRX84cRRamParoALikK7P6zLVeQYwMQxqkM4KimO5bGfSJWvk9"
            + "ufsAFoF2xOPsrIYATMjY+6r4rX7yeNZZXmOZMG0CUelmsgBYJjv/yrCLDDmgHlmp"
            + "M8USU2vq7MoPNI0l2sL7IlVxJ1yzYj58kYE0ziqXT3KPXTTRCPCUnmvv+jae6gFd"
            + "Nf0M+GKZA3F8YZ+aeHuzY6y3QGTMMk7WbiA11sWyIQU6pk/tQpHDdznkLCi7sbF8"
            + "00xdF8qlAgMBAAECggEAEap0yJKV0P5aIEboRsxZvKVxOm3BlLOVi5vgeZ1++hBd"
            + "DgukgEQHUQc6MJKjIjxMKuQeMNJiytZt7NvXttGWKJ8mINfR4FvhAD4s69+dOAA1"
            + "Z1gtP2NDZ06TZmZ+4OJwGmaC9ThlmfrmyoA43iHA81KMz3bVrLqQJg/W5ljoQe+j"
            + "gSAtX1abh5VyeP7XGJqXuDqzXxC/Iohst9DrYlRo9NSftg/dUcR7upes2uUEoU5V"
            + "AxFhrC/y+ex2TV5QwblXDe0QR6sUHXH2mtLRRas4c2CYrJW/cRJgHeCOAZqdm6t+"
            + "JD6aL3cDEUz4Oe8uZzh5Q9kVS1t+XLgBXFi7ytObEwKBgQDwDp2qQP+pb9aIGB6E"
            + "y29SSyO3z/gpKn7qxF9BYMiEb2gZd94didk+9XKmwOQHnoMdM+BQLYDF5G3Y93Ii"
            + "aMFaHzIeWukEWAvx3siC6mDnMUiYnjg4EWC6ET0z6MIwNeMIXtnNJQRIOtzrVAH7"
            + "DetpqOeOoGYZAcntw+yp6niJawKBgQDH3RKMe/mx2S5G/pUi7ldLuGfqVv6Bvy11"
            + "+GJre1i/xbbvWG1ww6byerK1sGnPHGpWP9QIfyTQ7SuP8dxFuuM/i+ZWYPtoVdMD"
            + "tnq78YwEzD4L2mTUTdxifusng5rFHtpGdQ/nUSvlp9U/A9yIKMyZqKBSgE5+8btB"
            + "APESZbewLwKBgQCJaTRi4nX1/SimGnhNt01vo8c8TnVUyxh/Ngz4lXfyJvtFqNGh"
            + "wuhyG3mXbk6Y9elDbBB4lLNjk5A1Y98XRzN2bOj5azx62hNsTgQkvBjf/dv6UIcJ"
            + "wRjHKVsJPbD6e74Lao/t18SNu/P9WMcReDRK9P4nLDWFFvsJeN8dnDOHJQKBgADR"
            + "Op4wc5jylmnb6Kg36Ut5+ZLPwEKvkXQGDAD8hCRknpbj+a6YXjpnngt4KTabmyO3"
            + "JxrRykjAb4krKAdw+DTuUYbQ5rZKg45kVKQoHLZ4T1ilD/x+RQRyGGwU8bEUqzfW"
            + "irYbct6BjTGwxloYMJ4APoeX1rpWKrndUx8MI3ApAoGAD8sPAfAQCKwd4LfIPAZK"
            + "584dxLwYYBqzuyvisPYI0elkTz4NdCS68L0dLjQnkvJ8YVaXTICFWAPUtH85zCLt"
            + "RYCpOE/xLwpS0+U3It5V0H6GIwfQhdJ6a8SOTntNlCbpqcdCXasQZ6Z54lRXcOg+"
            + "iwBfHt40ONuqmtIaN2KQhog=";

    private static final String KEY_NAME = "mengcong@car";

    private static final int A_VERSION = 0x01000000;
    private static final int MAX_PAYLOAD = 4096;

    private static final int CMD_CNXN = 0x4e584e43;
    private static final int CMD_AUTH = 0x48545541;
    private static final int CMD_OPEN = 0x4e45504f;
    private static final int CMD_OKAY = 0x59414b4f;
    private static final int CMD_CLSE = 0x45534c43;
    private static final int CMD_WRTE = 0x45545257;

    /** 车机无线调试默认端口：小鹏 5050，通用 5555 */
    public static final int[] PORTS = {5050, 5555};

    private static byte[] sPubKey;
    private static PrivateKey sPrivKey;

    private AdbShell() { }

    /** 探测某个端口能不能拿到 shell */
    public static boolean available(int port) {
        String r = exec("echo __MC_ADB_OK__", port);
        return r != null && r.contains("__MC_ADB_OK__");
    }

    /** 依次探测 5050 / 5555，返回可用的端口，都不行返回 0 */
    public static int findPort() {
        for (int p : PORTS) {
            if (available(p)) return p;
        }
        return 0;
    }

    /**
     * 在本机 adbd 上跑一条 shell 命令并返回输出；失败返回以 "ERR " 开头的字符串。
     */
    public static String exec(String cmd, int port) {
        Socket sock = null;
        try {
            sock = new Socket();
            sock.connect(new InetSocketAddress("127.0.0.1", port), 4000);
            sock.setSoTimeout(15000);
            DataOutputStream out = new DataOutputStream(sock.getOutputStream());
            DataInputStream in = new DataInputStream(sock.getInputStream());
            send(out, CMD_CNXN, A_VERSION, MAX_PAYLOAD, "host::\0".getBytes("UTF-8"));
            boolean signed = false;
            boolean opened = false;
            int localId = 1;
            int remoteId = 0;
            StringBuilder sb = new StringBuilder();
            long deadline = System.currentTimeMillis() + 20000L;
            byte[] buf = new byte[MAX_PAYLOAD];
            while (System.currentTimeMillis() < deadline) {
                byte[] hdr = readFully(in, 24);
                if (hdr == null) break;
                int c = le32(hdr, 0);
                int a0 = le32(hdr, 4);
                int a1 = le32(hdr, 8);
                int len = le32(hdr, 12);
                if (len < 0 || len > 1024 * 1024) break;
                byte[] data = new byte[0];
                if (len > 0) {
                    data = readFully(in, len);
                    if (data == null) break;
                }
                if (c == CMD_CNXN) {
                    if (!opened) {
                        send(out, CMD_OPEN, localId, 0, ("shell:" + cmd + "\0").getBytes("UTF-8"));
                        opened = true;
                    }
                } else if (c == CMD_AUTH) {
                    if (a0 == 1) { // TOKEN：第一次回签名，第二次回公钥（车机收到公钥会弹「允许调试吗」）
                        if (!signed) {
                            send(out, CMD_AUTH, 2, 0, sign(data));
                            signed = true;
                        } else {
                            send(out, CMD_AUTH, 3, 0, publicKey());
                        }
                    }
                } else if (c == CMD_OKAY) {
                    if (remoteId == 0) remoteId = a1;
                } else if (c == CMD_WRTE) {
                    if (remoteId == 0) remoteId = a0;
                    if (data.length > 0) sb.append(new String(data, "UTF-8"));
                    send(out, CMD_OKAY, localId, remoteId, new byte[0]);
                } else if (c == CMD_CLSE) {
                    break;
                }
            }
            return sb.toString();
        } catch (Throwable e) {
            return "ERR " + e.getClass().getSimpleName() + (e.getMessage() == null ? "" : (":" + e.getMessage()));
        } finally {
            try {
                if (sock != null) sock.close();
            } catch (Throwable ignore) { }
        }
    }

    /* ---------------- ADB 协议小工具 ---------------- */

    private static void send(DataOutputStream out, int cmd, int a0, int a1, byte[] payload)
            throws Exception {
        CRC32 crc = new CRC32();
        crc.update(payload);
        byte[] pkt = new byte[payload.length + 24];
        put32(pkt, 0, cmd);
        put32(pkt, 4, a0);
        put32(pkt, 8, a1);
        put32(pkt, 12, payload.length);
        put32(pkt, 16, (int) crc.getValue());
        put32(pkt, 20, ~cmd);
        System.arraycopy(payload, 0, pkt, 24, payload.length);
        out.write(pkt);
        out.flush();
    }

    private static int le32(byte[] b, int i) {
        return (b[i] & 0xFF) | ((b[i + 1] & 0xFF) << 8) | ((b[i + 2] & 0xFF) << 16) | ((b[i + 3] & 0xFF) << 24);
    }

    private static void put32(byte[] b, int i, int v) {
        b[i] = (byte) (v & 0xFF);
        b[i + 1] = (byte) ((v >> 8) & 0xFF);
        b[i + 2] = (byte) ((v >> 16) & 0xFF);
        b[i + 3] = (byte) ((v >> 24) & 0xFF);
    }

    private static byte[] readFully(InputStream in, int n) throws Exception {
        byte[] b = new byte[n];
        int off = 0;
        while (off < n) {
            int r = in.read(b, off, n - off);
            if (r < 0) return null;
            off += r;
        }
        return b;
    }

    private static synchronized PrivateKey privateKey() throws Exception {
        if (sPrivKey == null) {
            byte[] der = Base64.decode(PRIV_B64, Base64.DEFAULT);
            sPrivKey = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der));
        }
        return sPrivKey;
    }

    /** adbd 要的签名：SHA1 DigestInfo 前缀 + token 的摘要，用 RSA 私钥做 PKCS#1 v1.5 运算（和电脑 adb 一样） */
    private static byte[] sign(byte[] token) throws Exception {
        byte[] prefix = {48, 33, 48, 9, 6, 5, 43, 14, 3, 2, 26, 5, 0, 4, 20};
        byte[] d = MessageDigest.getInstance("SHA1").digest(token);
        byte[] inp = new byte[prefix.length + d.length];
        System.arraycopy(prefix, 0, inp, 0, prefix.length);
        System.arraycopy(d, 0, inp, prefix.length, d.length);
        Cipher c = Cipher.getInstance("RSA/ECB/PKCS1Padding");
        c.init(Cipher.ENCRYPT_MODE, privateKey());
        return c.doFinal(inp);
    }

    /** Android adbd 的公钥格式：读入编码（base64）+ 空格 + 名字 + '\0' */
    private static synchronized byte[] publicKey() throws Exception {
        if (sPubKey != null) return sPubKey;
        RSAPrivateCrtKey k = (RSAPrivateCrtKey) privateKey();
        BigInteger n = k.getModulus();
        BigInteger e = k.getPublicExponent();
        int words = (n.bitLength() + 31) / 32;
        int bytes = words * 4;
        BigInteger two32 = BigInteger.ONE.shiftLeft(32);
        BigInteger inv = n.mod(two32).modInverse(two32);   // n0^-1 mod 2^32
        long n0inv = two32.subtract(inv).longValue();       // -n0^-1 mod 2^32
        BigInteger r = BigInteger.ONE.shiftLeft(bytes * 8);
        BigInteger rr = r.multiply(r).mod(n);               // R^2 mod N
        byte[] buf = new byte[4 + 4 + bytes + bytes + 4];
        put32(buf, 0, words);
        put32(buf, 4, (int) n0inv);
        putLe(buf, 8, n, bytes);
        putLe(buf, 8 + bytes, rr, bytes);
        put32(buf, 8 + bytes * 2, e.intValue());
        String s = Base64.encodeToString(buf, Base64.NO_WRAP) + " " + KEY_NAME + "\0";
        sPubKey = s.getBytes("UTF-8");
        return sPubKey;
    }

    /** 把 BigInteger 按小端写进 buf（固定 bytes 长度） */
    private static void putLe(byte[] buf, int off, BigInteger v, int bytes) {
        byte[] be = v.toByteArray();
        for (int i = 0; i < bytes; i++) {
            int idx = be.length - 1 - i;
            buf[off + i] = idx >= 0 ? be[idx] : (byte) 0;
        }
    }
}
