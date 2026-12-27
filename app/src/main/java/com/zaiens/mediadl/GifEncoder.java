package com.zaiens.mediadl;

import android.graphics.Bitmap;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Arrays;

/**
 * 纯 Java GIF89a 动画编码器：NeuQuant 256 色量化 + 逐帧局部调色板 + LZW 压缩。
 * 无第三方依赖，逐帧写入输出流，内存占用小。
 */
public class GifEncoder {
    private final OutputStream out;
    private final int width;
    private final int height;
    private final int delayCs;
    private final boolean loop;
    private boolean started = false;

    public GifEncoder(OutputStream out, int width, int height, int delayCs, boolean loop) throws IOException {
        this.out = out;
        this.width = width;
        this.height = height;
        this.delayCs = Math.max(2, delayCs);
        this.loop = loop;
        start();
    }

    private void writeShortLE(int v) throws IOException {
        out.write(v & 0xff);
        out.write((v >> 8) & 0xff);
    }

    private void start() throws IOException {
        out.write("GIF89a".getBytes("US-ASCII"));
        writeShortLE(width);
        writeShortLE(height);
        // 无全局调色板，颜色分辨率 8bit（0x70），每帧带局部调色板
        out.write(0x70);
        out.write(0);
        out.write(0);
        if (loop) {
            // NETSCAPE2.0 无限循环扩展
            out.write(new byte[]{0x21, (byte) 0xFF, 0x0B});
            out.write("NETSCAPE2.0".getBytes("US-ASCII"));
            out.write(new byte[]{0x03, 0x01, 0x00, 0x00, 0x00});
        }
        started = true;
    }

    public void addFrame(Bitmap bmp) throws IOException {
        int w = bmp.getWidth();
        int h = bmp.getHeight();
        int[] argb = new int[w * h];
        bmp.getPixels(argb, 0, w, 0, 0, w, h);
        byte[] rgb = new byte[w * h * 3];
        for (int i = 0; i < argb.length; i++) {
            int c = argb[i];
            rgb[i * 3] = (byte) ((c >> 16) & 0xff);
            rgb[i * 3 + 1] = (byte) ((c >> 8) & 0xff);
            rgb[i * 3 + 2] = (byte) (c & 0xff);
        }
        addRgbFrame(rgb);
    }

    /** 写入一帧 RGB888 像素（长度须为 width*height*3）。抽成独立方法便于桌面端验证编码正确性。 */
    public void addRgbFrame(byte[] rgb) throws IOException {
        if (!started) throw new IOException("encoder not started");
        NeuQuant nq = new NeuQuant(rgb, width * height, 30);
        nq.buildColormap();
        byte[] indexed = new byte[width * height];
        for (int i = 0, p = 0; i < indexed.length; i++, p += 3) {
            indexed[i] = (byte) nq.mapNearest(rgb[p] & 0xff, rgb[p + 1] & 0xff, rgb[p + 2] & 0xff);
        }

        // Graphic Control Extension（处置方式 1 = 保留上一帧，无透明色）
        out.write(0x21);
        out.write(0xF9);
        out.write(4);
        out.write(0x04);
        writeShortLE(delayCs);
        out.write(0);
        out.write(0);

        // Image Descriptor + 局部 256 色调色板
        out.write(0x2C);
        writeShortLE(0);
        writeShortLE(0);
        writeShortLE(width);
        writeShortLE(height);
        out.write(0x87); // LCT 标志 + 2^(7+1)=256 色
        out.write(nq.paletteBytes);

        // LZW 图像数据
        LzwEncoder.encode(indexed, out);
    }

    public void finish() throws IOException {
        if (started) {
            out.write(0x3B);
            out.flush();
            started = false;
        }
    }

    /** NeuQuant 自适应 256 色调色板量化（RGB 顺序，线性精确查找最近色，避免索引表误差）。 */
    static class NeuQuant {
        private static final int netsize = 256;
        private static final int prime1 = 499, prime2 = 491, prime3 = 487, prime4 = 503;
        private static final int minpicturebytes = 3 * 256;
        private static final int maxnetpos = netsize - 1;
        private static final int netbiasshift = 4;
        private static final int ncycles = 100;
        private static final int intbiasshift = 16;
        private static final int intbias = 1 << intbiasshift;
        private static final int gammashift = 10;
        private static final int betashift = 10;
        private static final int beta = (intbias >> betashift);
        private static final int betagamma = (intbias << (gammashift - betashift));
        private static final int initrad = (netsize >> 3);
        private static final int radiusbiasshift = 6;
        private static final int radiusbias = 1 << radiusbiasshift;
        private static final int initradius = (initrad * radiusbias);
        private static final int radiusdec = 30;
        private static final int alphabiasshift = 10;
        private static final int initalpha = 1 << alphabiasshift;
        private static final int radbiasshift = 8;
        private static final int radbias = 1 << radbiasshift;
        private static final int alpharadbias = (1 << (alphabiasshift + radbiasshift));

        private final byte[] picture;
        private final int lengthcount;
        private final int samplefac;
        private final int[][] network = new int[netsize][3];
        private final int[] netindex = new int[32768];
        private final int[] bias = new int[netsize];
        private final int[] freq = new int[netsize];
        private final int[] radpower = new int[initrad + 1];
        final byte[] paletteBytes = new byte[netsize * 3];
        private int alphadec;

        NeuQuant(byte[] picture, int lengthcount, int samplefac) {
            this.picture = picture;
            this.lengthcount = lengthcount;
            this.samplefac = samplefac;
        }

        void buildColormap() {
            initNet();
            learn();
            // 按 R 主序预建 32x32x32 最近色索引表，兼顾精度与速度
            for (int ri = 0; ri < 32; ri++) {
                int r = ri << (netbiasshift + 3);
                for (int gi = 0; gi < 32; gi++) {
                    int g = gi << (netbiasshift + 3);
                    for (int bi = 0; bi < 32; bi++) {
                        int b = bi << (netbiasshift + 3);
                        netindex[(ri << 10) | (gi << 5) | bi] = (byte) findNearestIndex(r, g, b);
                    }
                }
            }
            for (int i = 0; i < netsize; i++) {
                paletteBytes[i * 3] = (byte) (network[i][0] >> netbiasshift);
                paletteBytes[i * 3 + 1] = (byte) (network[i][1] >> netbiasshift);
                paletteBytes[i * 3 + 2] = (byte) (network[i][2] >> netbiasshift);
            }
        }

        private void initNet() {
            for (int i = 0; i < netsize; i++) {
                network[i][0] = network[i][1] = network[i][2] = (i << (netbiasshift + 8)) / netsize;
                freq[i] = intbias / netsize;
                bias[i] = 0;
            }
        }

        private int contest(int r, int g, int b) {
            int bestd = Integer.MAX_VALUE, bestbiasd = bestd;
            int bestpos = -1, bestbiaspos = -1;
            for (int i = 0; i < netsize; i++) {
                int[] n = network[i];
                int dist = n[0] - r; if (dist < 0) dist = -dist;
                int a = n[1] - g; if (a < 0) a = -a; dist += a;
                a = n[2] - b; if (a < 0) a = -a; dist += a;
                if (dist < bestd) { bestd = dist; bestpos = i; }
                int biasdist = dist - (bias[i] >> (intbiasshift - alphabiasshift));
                if (biasdist < bestbiasd) { bestbiasd = biasdist; bestbiaspos = i; }
                int betafreq = freq[i] >> betashift;
                freq[i] -= betafreq;
                bias[i] += (betafreq << gammashift);
            }
            freq[bestpos] += beta;
            bias[bestpos] -= betagamma;
            return bestbiaspos;
        }

        private void altersingle(int alpha, int i, int r, int g, int b) {
            int[] n = network[i];
            n[0] -= (alpha * (n[0] - r)) / initalpha;
            n[1] -= (alpha * (n[1] - g)) / initalpha;
            n[2] -= (alpha * (n[2] - b)) / initalpha;
        }

        private void alterneigh(int radius, int i, int r, int g, int b) {
            int lo = i - radius; if (lo < -1) lo = -1;
            int hi = i + radius; if (hi > netsize) hi = netsize;
            int j = i + 1, k = i - 1, m = 1;
            while ((j < hi) || (k > lo)) {
                int a = radpower[m++];
                if (j < hi) {
                    int[] p = network[j++];
                    p[0] -= (a * (p[0] - r)) / alpharadbias;
                    p[1] -= (a * (p[1] - g)) / alpharadbias;
                    p[2] -= (a * (p[2] - b)) / alpharadbias;
                }
                if (k > lo) {
                    int[] p = network[k--];
                    p[0] -= (a * (p[0] - r)) / alpharadbias;
                    p[1] -= (a * (p[1] - g)) / alpharadbias;
                    p[2] -= (a * (p[2] - b)) / alpharadbias;
                }
            }
        }

        private void learn() {
            int i = 0;
            alphadec = 30 + ((samplefac - 1) / 3);
            int pix = 0, lim = lengthcount;
            int samplepixels = lengthcount / samplefac;
            int delta = samplepixels / ncycles;
            int alpha = initalpha;
            int radius = initradius;
            int rad = radius >> radiusbiasshift;
            if (rad <= 1) rad = 0;
            for (i = 0; i < rad; i++) {
                radpower[i] = alpha * (((rad * rad - i * i) * radbias) / (rad * rad));
            }
            int sf = samplefac;
            if (lengthcount < minpicturebytes) sf = 1;
            int step;
            if (sf == 1) step = 3;
            else if ((lengthcount % prime1) != 0) step = 3 * prime1;
            else if ((lengthcount % prime2) != 0) step = 3 * prime2;
            else if ((lengthcount % prime3) != 0) step = 3 * prime3;
            else step = 3 * prime4;

            i = 0;
            while (i < samplepixels) {
                int idx = pix * 3;
                int r = (picture[idx] & 0xff) << netbiasshift;
                int g = (picture[idx + 1] & 0xff) << netbiasshift;
                int b = (picture[idx + 2] & 0xff) << netbiasshift;
                int j = contest(r, g, b);
                altersingle(alpha, j, r, g, b);
                if (rad != 0) alterneigh(rad, j, r, g, b);
                pix += step;
                if (pix >= lim) pix -= lengthcount;
                i++;
                if (delta == 0) delta = 1;
                if (i % delta == 0) {
                    alpha -= alpha / alphadec;
                    radius -= radius / radiusdec;
                    rad = radius >> radiusbiasshift;
                    if (rad <= 1) rad = 0;
                    for (j = 0; j < rad; j++) {
                        radpower[j] = alpha * (((rad * rad - j * j) * radbias) / (rad * rad));
                    }
                }
            }
        }

        private int findNearestIndex(int r, int g, int b) {
            int bestd = Integer.MAX_VALUE;
            int best = 0;
            for (int i = 0; i < netsize; i++) {
                int[] n = network[i];
                int dr = n[0] - r; if (dr < 0) dr = -dr;
                int dg = n[1] - g; if (dg < 0) dg = -dg;
                int db = n[2] - b; if (db < 0) db = -db;
                int d = dr + dg + db;
                if (d < bestd) { bestd = d; best = i; }
            }
            return best;
        }

        int mapNearest(int r, int g, int b) {
            return netindex[((r >> 3) << 10) | ((g >> 3) << 5) | (b >> 3)] & 0xff;
        }
    }

    /** GIF89a 变长码 LZW 压缩器（开放寻址哈希表 + 按解码器同步节奏扩码宽）。 */
    static class LzwEncoder {
        private static final int HASH_BITS = 16;
        private static final int HASH_SIZE = 1 << HASH_BITS;

        static void encode(byte[] pixels, OutputStream out) throws IOException {
            if (pixels.length == 0) throw new IOException("empty frame");
            final int initCodeSize = 8;
            out.write(initCodeSize); // 首字节为最小码长

            ByteArrayOutputStream bits = new ByteArrayOutputStream(pixels.length * 2);
            BitWriter bw = new BitWriter(out);

            final int clearCode = 1 << initCodeSize; // 256
            final int eofCode = clearCode + 1;       // 257
            final int maxbits = 12;

            int[] keys = new int[HASH_SIZE];
            int[] vals = new int[HASH_SIZE];
            Arrays.fill(keys, -1);

            int nBits = initCodeSize + 1;
            int maxCode = (1 << nBits) - 1;
            int nextCode = clearCode + 2;

            bw.write(clearCode, nBits);

            int prefix = pixels[0] & 0xff;
            for (int k = 1; k < pixels.length; k++) {
                int c = pixels[k] & 0xff;
                int key = (prefix << 8) | c;
                int slot = hash(key);
                while (true) {
                    int existing = keys[slot];
                    if (existing == key) {
                        prefix = vals[slot];
                        break;
                    }
                    if (existing == -1) {
                        // 未命中：先输出当前前缀编码
                        bw.write(prefix, nBits);
                        if (nextCode < (1 << maxbits)) {
                            keys[slot] = key;
                            vals[slot] = nextCode;
                            nextCode++;
                            // 与解码器同步：解码器在读完下一个码后才把新项加入字典
                            if (nextCode - 1 > maxCode) {
                                nBits++;
                                maxCode = (1 << nBits) - 1;
                            }
                        } else {
                            // 字典已满（4096）：发送 ClearCode 并重建字典
                            bw.write(clearCode, nBits);
                            Arrays.fill(keys, -1);
                            nextCode = clearCode + 2;
                            nBits = initCodeSize + 1;
                            maxCode = (1 << nBits) - 1;
                        }
                        prefix = c;
                        break;
                    }
                    slot = (slot + 1) & (HASH_SIZE - 1);
                }
            }
            bw.write(prefix, nBits);
            bw.write(eofCode, nBits);
            bw.flushBits();
            out.write(0x00); // 数据子块结束标志
        }

        private static int hash(int key) {
            return ((key * 0x9E3779B1) >>> (32 - HASH_BITS)) & (HASH_SIZE - 1);
        }

        /** 将低位优先的码流打包成字节，并按 GIF 规范每 255 字节拆成子块写入。 */
        static class BitWriter {
            private final OutputStream out;
            private final byte[] block = new byte[255];
            private int blockLen = 0;
            private long accum = 0;
            private int bitCount = 0;

            BitWriter(OutputStream out) { this.out = out; }

            void write(int code, int nBits) throws IOException {
                accum |= ((long) code) << bitCount;
                bitCount += nBits;
                while (bitCount >= 8) {
                    putByte((byte) (accum & 0xff));
                    accum >>= 8;
                    bitCount -= 8;
                }
            }

            private void putByte(byte b) throws IOException {
                block[blockLen++] = b;
                if (blockLen == 255) flushBlock();
            }

            private void flushBlock() throws IOException {
                if (blockLen > 0) {
                    out.write(blockLen);
                    out.write(block, 0, blockLen);
                    blockLen = 0;
                }
            }

            void flushBits() throws IOException {
                while (bitCount > 0) {
                    putByte((byte) (accum & 0xff));
                    accum >>= 8;
                    bitCount = Math.max(0, bitCount - 8);
                }
                flushBlock();
            }
        }
    }
}
