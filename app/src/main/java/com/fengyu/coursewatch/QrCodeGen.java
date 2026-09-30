package com.fengyu.coursewatch;

import android.graphics.Bitmap;
import android.graphics.Color;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * Lightweight, zero-dependency QR Code generator in pure Java.
 * Based on Project Nayuki's public domain QR code implementation.
 */
public final class QrCodeGen {

    public enum Ecc {
        LOW(1), MEDIUM(0), QUARTILE(3), HIGH(2);
        final int formatBits;
        Ecc(int fb) { formatBits = fb; }
    }

    public final int version;
    public final int size;
    public final Ecc errorCorrectionLevel;
    public final int mask;
    private final boolean[][] modules;
    private final boolean[][] isFunction;

    public static QrCodeGen encodeText(String text, Ecc ecc) {
        Objects.requireNonNull(text);
        Objects.requireNonNull(ecc);
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        BitBuffer bb = new BitBuffer();
        bb.appendBits(0x4, 4); // Byte mode
        bb.appendBits(bytes.length, 8); // Character count for byte mode (versions 1-9)
        for (byte b : bytes) {
            bb.appendBits(b & 0xFF, 8);
        }
        return encodeSegments(bb, ecc, 1, 10, -1, true);
    }

    private static QrCodeGen encodeSegments(BitBuffer bb, Ecc ecc, int minVersion, int maxVersion, int mask, boolean boostEcc) {
        for (int v = minVersion; ; v++) {
            int dataCapacityBits = getNumDataCodewords(v, ecc) * 8;
            int usedBits = bb.length();
            if (usedBits <= dataCapacityBits) {
                return new QrCodeGen(v, ecc, bb, mask);
            }
            if (v >= maxVersion) {
                throw new IllegalArgumentException("Data too long to fit in QR Code");
            }
        }
    }

    private QrCodeGen(int ver, Ecc ecc, BitBuffer dataBits, int msk) {
        version = ver;
        size = ver * 4 + 17;
        errorCorrectionLevel = ecc;

        modules = new boolean[size][size];
        isFunction = new boolean[size][size];

        drawFunctionPatterns();
        byte[] allCodewords = addEccAndInterleave(dataBits);
        drawCodewords(allCodewords);

        if (msk < 0) {
            int minPenalty = Integer.MAX_VALUE;
            int bestMask = 0;
            for (int i = 0; i < 8; i++) {
                applyMask(i);
                drawFormatBits(i);
                int penalty = getPenaltyScore();
                if (penalty < minPenalty) {
                    minPenalty = penalty;
                    bestMask = i;
                }
                applyMask(i); // undo
            }
            msk = bestMask;
        }
        this.mask = msk;
        applyMask(msk);
        drawFormatBits(msk);
    }

    public boolean getModule(int x, int y) {
        return (x >= 0 && x < size && y >= 0 && y < size) && modules[y][x];
    }

    public Bitmap toBitmap(int scale, int border) {
        if (scale <= 0 || border < 0) throw new IllegalArgumentException();
        int outSize = (size + border * 2) * scale;
        Bitmap bmp = Bitmap.createBitmap(outSize, outSize, Bitmap.Config.ARGB_8888);
        int[] pixels = new int[outSize * outSize];
        Arrays.fill(pixels, Color.WHITE);

        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                if (getModule(x, y)) {
                    int startX = (x + border) * scale;
                    int startY = (y + border) * scale;
                    for (int dy = 0; dy < scale; dy++) {
                        int rowOffset = (startY + dy) * outSize;
                        for (int dx = 0; dx < scale; dx++) {
                            pixels[rowOffset + startX + dx] = Color.BLACK;
                        }
                    }
                }
            }
        }
        bmp.setPixels(pixels, 0, outSize, 0, 0, outSize, outSize);
        return bmp;
    }

    private void drawFunctionPatterns() {
        for (int i = 0; i < size; i++) {
            setFunctionModule(6, i, i % 2 == 0);
            setFunctionModule(i, 6, i % 2 == 0);
        }
        drawFinderPattern(3, 3);
        drawFinderPattern(size - 4, 3);
        drawFinderPattern(3, size - 4);

        int[] alignGrid = getAlignmentPatternPositions(version);
        for (int y : alignGrid) {
            for (int x : alignGrid) {
                if (!(x == 6 && y == 6 || x == 6 && y == size - 7 || x == size - 7 && y == 6)) {
                    drawAlignmentPattern(x, y);
                }
            }
        }

        drawFormatBits(0); // Dummy
        if (version >= 7) drawVersion();
    }

    private void drawFormatBits(int msk) {
        int data = errorCorrectionLevel.formatBits << 3 | msk;
        int rem = data;
        for (int i = 0; i < 10; i++) rem = (rem << 1) ^ ((rem >>> 9) * 0x537);
        int bits = (data << 10 | rem) ^ 0x5412;

        for (int i = 0; i <= 5; i++) setFunctionModule(8, i, getBit(bits, i));
        setFunctionModule(8, 7, getBit(bits, 6));
        setFunctionModule(8, 8, getBit(bits, 7));
        setFunctionModule(7, 8, getBit(bits, 8));
        for (int i = 9; i < 15; i++) setFunctionModule(14 - i, 8, getBit(bits, i));

        for (int i = 0; i < 8; i++) setFunctionModule(size - 1 - i, 8, getBit(bits, i));
        for (int i = 8; i < 15; i++) setFunctionModule(8, size - 15 + i, getBit(bits, i));
        setFunctionModule(8, size - 8, true); // Dark module
    }

    private void drawVersion() {
        int rem = version;
        for (int i = 0; i < 12; i++) rem = (rem << 1) ^ ((rem >>> 11) * 0x1F25);
        int bits = version << 12 | rem;
        for (int i = 0; i < 18; i++) {
            boolean bit = getBit(bits, i);
            int a = size - 11 + i % 3;
            int b = i / 3;
            setFunctionModule(a, b, bit);
            setFunctionModule(b, a, bit);
        }
    }

    private void drawFinderPattern(int x, int y) {
        for (int dy = -4; dy <= 4; dy++) {
            for (int dx = -4; dx <= 4; dx++) {
                int dist = Math.max(Math.abs(dx), Math.abs(dy));
                int xx = x + dx, yy = y + dy;
                if (xx >= 0 && xx < size && yy >= 0 && yy < size) {
                    setFunctionModule(xx, yy, dist != 2 && dist != 4);
                }
            }
        }
    }

    private void drawAlignmentPattern(int x, int y) {
        for (int dy = -2; dy <= 2; dy++) {
            for (int dx = -2; dx <= 2; dx++) {
                setFunctionModule(x + dx, y + dy, Math.max(Math.abs(dx), Math.abs(dy)) != 1);
            }
        }
    }

    private void setFunctionModule(int x, int y, boolean isDark) {
        modules[y][x] = isDark;
        isFunction[y][x] = true;
    }

    private byte[] addEccAndInterleave(BitBuffer dataBits) {
        int numDataCodewords = getNumDataCodewords(version, errorCorrectionLevel);
        BitBuffer bb = new BitBuffer(dataBits);
        for (int i = 0; i < 4 && bb.length() < numDataCodewords * 8; i++) bb.appendBits(0, 1);
        while (bb.length() % 8 != 0) bb.appendBits(0, 1);
        for (int padByte = 0xEC; bb.length() < numDataCodewords * 8; padByte ^= 0xEC ^ 0x11) {
            bb.appendBits(padByte, 8);
        }

        byte[] dataCodewords = new byte[bb.length() / 8];
        for (int i = 0; i < dataCodewords.length; i++) {
            dataCodewords[i] = (byte) bb.getByte(i);
        }

        int numBlocks = NUM_ERROR_CORRECTION_BLOCKS[errorCorrectionLevel.ordinal()][version];
        int blockEccLen = ECC_CODEWORDS_PER_BLOCK[errorCorrectionLevel.ordinal()][version];
        int rawCodewords = getNumRawDataModules(version) / 8;
        int numShortBlocks = numBlocks - rawCodewords % numBlocks;
        int shortBlockLen = rawCodewords / numBlocks;

        byte[][] blocks = new byte[numBlocks][];
        byte[] rsGen = reedSolomonComputeDivisor(blockEccLen);

        for (int i = 0, k = 0; i < numBlocks; i++) {
            int datLen = shortBlockLen - blockEccLen + (i >= numShortBlocks ? 1 : 0);
            byte[] block = new byte[datLen + blockEccLen];
            System.arraycopy(dataCodewords, k, block, 0, datLen);
            k += datLen;
            byte[] ecc = reedSolomonComputeRemainder(block, datLen, rsGen);
            System.arraycopy(ecc, 0, block, datLen, blockEccLen);
            blocks[i] = block;
        }

        byte[] result = new byte[rawCodewords];
        int k = 0;
        // Interleave data separately from ECC. Short blocks have one fewer
        // data byte; they do not contain a placeholder byte to skip.
        int maxDataLen = shortBlockLen - blockEccLen + (numShortBlocks < numBlocks ? 1 : 0);
        for (int i = 0; i < maxDataLen; i++) {
            for (byte[] block : blocks) {
                if (i < block.length - blockEccLen) result[k++] = block[i];
            }
        }
        for (int i = 0; i < blockEccLen; i++) {
            for (byte[] block : blocks) result[k++] = block[block.length - blockEccLen + i];
        }
        if (k != rawCodewords) throw new AssertionError("Incomplete QR codewords");
        return result;
    }

    private void drawCodewords(byte[] allCodewords) {
        int i = 0;
        for (int right = size - 1; right >= 1; right -= 2) {
            if (right == 6) right = 5;
            for (int vert = 0; vert < size; vert++) {
                for (int j = 0; j < 2; j++) {
                    int x = right - j;
                    boolean upward = ((right + 1) & 2) == 0;
                    int y = upward ? size - 1 - vert : vert;
                    if (!isFunction[y][x] && i < allCodewords.length * 8) {
                        modules[y][x] = getBit(allCodewords[i >>> 3], 7 - (i & 7));
                        i++;
                    }
                }
            }
        }
    }

    private void applyMask(int msk) {
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                if (!isFunction[y][x]) {
                    boolean invert;
                    switch (msk) {
                        case 0: invert = (x + y) % 2 == 0; break;
                        case 1: invert = y % 2 == 0; break;
                        case 2: invert = x % 3 == 0; break;
                        case 3: invert = (x + y) % 3 == 0; break;
                        case 4: invert = (x / 3 + y / 2) % 2 == 0; break;
                        case 5: invert = x * y % 2 + x * y % 3 == 0; break;
                        case 6: invert = (x * y % 2 + x * y % 3) % 2 == 0; break;
                        case 7: invert = ((x + y) % 2 + x * y % 3) % 2 == 0; break;
                        default: throw new AssertionError();
                    }
                    modules[y][x] ^= invert;
                }
            }
        }
    }

    private int getPenaltyScore() {
        int penalty = 0;
        for (int y = 0; y < size; y++) {
            boolean runColor = false;
            int runVal = 0;
            for (int x = 0; x < size; x++) {
                if (modules[y][x] == runColor) {
                    runVal++;
                    if (runVal == 5) penalty += 3;
                    else if (runVal > 5) penalty++;
                } else {
                    runColor = modules[y][x];
                    runVal = 1;
                }
            }
        }
        for (int x = 0; x < size; x++) {
            boolean runColor = false;
            int runVal = 0;
            for (int y = 0; y < size; y++) {
                if (modules[y][x] == runColor) {
                    runVal++;
                    if (runVal == 5) penalty += 3;
                    else if (runVal > 5) penalty++;
                } else {
                    runColor = modules[y][x];
                    runVal = 1;
                }
            }
        }
        return penalty;
    }

    private static boolean getBit(int val, int i) {
        return ((val >>> i) & 1) != 0;
    }

    private static int[] getAlignmentPatternPositions(int ver) {
        if (ver == 1) return new int[]{};
        int num = ver / 7 + 2;
        int step = (ver == 32) ? 26 : (ver * 4 + num * 2 + 1) / (num * 2 - 2) * 2;
        int[] result = new int[num];
        result[0] = 6;
        for (int i = result.length - 1, pos = ver * 4 + 10; i >= 1; i--, pos -= step) {
            result[i] = pos;
        }
        return result;
    }

    private static int getNumRawDataModules(int ver) {
        int res = (16 * ver + 128) * ver + 64;
        if (ver >= 2) {
            int numAlign = ver / 7 + 2;
            res -= (25 * numAlign - 10) * numAlign - 55;
            if (ver >= 7) res -= 36;
        }
        return res;
    }

    private static int getNumDataCodewords(int ver, Ecc ecc) {
        return getNumRawDataModules(ver) / 8 - ECC_CODEWORDS_PER_BLOCK[ecc.ordinal()][ver] * NUM_ERROR_CORRECTION_BLOCKS[ecc.ordinal()][ver];
    }

    private static byte[] reedSolomonComputeDivisor(int degree) {
        byte[] result = new byte[degree];
        result[degree - 1] = 1;
        int root = 1;
        for (int i = 0; i < degree; i++) {
            for (int j = 0; j < degree; j++) {
                result[j] = (byte) reedSolomonMultiply(result[j] & 0xFF, root);
                if (j + 1 < degree) result[j] ^= result[j + 1];
            }
            root = reedSolomonMultiply(root, 0x02);
        }
        return result;
    }

    private static byte[] reedSolomonComputeRemainder(byte[] data, int dataLen, byte[] divisor) {
        byte[] result = new byte[divisor.length];
        for (int i = 0; i < dataLen; i++) {
            int factor = (data[i] ^ result[0]) & 0xFF;
            System.arraycopy(result, 1, result, 0, divisor.length - 1);
            result[divisor.length - 1] = 0;
            for (int j = 0; j < divisor.length; j++) {
                result[j] ^= reedSolomonMultiply(divisor[j] & 0xFF, factor);
            }
        }
        return result;
    }

    private static int reedSolomonMultiply(int x, int y) {
        int z = 0;
        for (int i = 7; i >= 0; i--) {
            z = (z << 1) ^ ((z >>> 7) * 0x11D);
            z ^= ((y >>> i) & 1) * x;
        }
        return z;
    }

    private static final byte[][] ECC_CODEWORDS_PER_BLOCK = {
        {-1, 7, 10, 15, 20, 26, 18, 20, 24, 30, 18}, // LOW
        {-1, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26}, // MEDIUM
        {-1, 13, 22, 18, 26, 18, 24, 18, 22, 20, 24}, // QUARTILE
        {-1, 17, 28, 22, 16, 22, 28, 26, 26, 24, 28}  // HIGH
    };

    private static final byte[][] NUM_ERROR_CORRECTION_BLOCKS = {
        {-1, 1, 1, 1, 1, 1, 2, 2, 2, 2, 4}, // LOW
        {-1, 1, 1, 1, 2, 2, 4, 4, 4, 5, 5}, // MEDIUM
        {-1, 1, 1, 2, 2, 4, 4, 6, 6, 8, 8}, // QUARTILE
        {-1, 1, 1, 2, 4, 4, 4, 5, 6, 8, 8}  // HIGH
    };

    private static final class BitBuffer {
        private final List<Boolean> bits = new ArrayList<>();
        BitBuffer() {}
        BitBuffer(BitBuffer other) { bits.addAll(other.bits); }
        int length() { return bits.size(); }
        void appendBits(int val, int len) {
            for (int i = len - 1; i >= 0; i--) bits.add(getBit(val, i));
        }
        int getByte(int byteIndex) {
            int b = 0;
            for (int i = 0; i < 8; i++) {
                if (bits.get(byteIndex * 8 + i)) b |= (1 << (7 - i));
            }
            return b;
        }
    }
}
