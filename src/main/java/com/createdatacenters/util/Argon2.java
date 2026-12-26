package com.createdatacenters.util;

/**
 * Compact Argon2 implementation (v1.3, Argon2i/d/id) used for hashing server root passwords.
 * The mixing function follows RFC 9106: BLAKE2b pre-hash, BlaMka compression over 1 KiB blocks,
 * data-independent indexing for Argon2i/Argon2id first half, data-dependent afterwards.
 */
public final class Argon2 {
    private Argon2() {}

    public static final int TYPE_D = 0;
    public static final int TYPE_I = 1;
    public static final int TYPE_ID = 2;

    private static final int BLOCK_SIZE = 1024;
    private static final int QWORDS = 128;
    private static final int ADDRESSES_IN_BLOCK = 128;
    private static final int SYNC_POINTS = 4;
    private static final long M32L = 0xFFFFFFFFL;

    public static byte[] hash(int type, byte[] password, byte[] salt, byte[] secret, byte[] ad,
                              int iterations, int memoryKb, int lanes, int outLen) {
        if (lanes < 1) throw new IllegalArgumentException("lanes must be >= 1");
        if (iterations < 1) throw new IllegalArgumentException("iterations must be >= 1");
        if (outLen < 4) throw new IllegalArgumentException("outLen must be >= 4");
        int segmentLength = Math.max(memoryKb, 8 * lanes) / (SYNC_POINTS * lanes);
        int laneLength = segmentLength * SYNC_POINTS;
        int memoryBlocks = lanes * laneLength;
        Block[] memory = new Block[memoryBlocks];
        for (int i = 0; i < memoryBlocks; i++) memory[i] = new Block();
        Filler filler = new Filler();
        try {
            initialize(memory, filler, password, salt, secret, ad, iterations, memoryBlocks, lanes, outLen, type, laneLength);
            fillMemoryBlocks(memory, filler, iterations, lanes, laneLength, segmentLength, memoryBlocks, type);
            return digest(memory, lanes, laneLength, outLen);
        } finally {
            for (Block b : memory) {
                if (b != null) java.util.Arrays.fill(b.v, 0);
            }
            filler.clear();
        }
    }

    private static void initialize(Block[] memory, Filler filler, byte[] password, byte[] salt, byte[] secret, byte[] ad,
                                   int iterations, int memoryBlocks, int lanes, int outLen, int type, int laneLength) {
        byte[] values = new byte[24];
        putIntLe(values, 0, lanes);
        putIntLe(values, 4, outLen);
        putIntLe(values, 8, memoryBlocks);
        putIntLe(values, 12, iterations);
        putIntLe(values, 16, 0x13);
        putIntLe(values, 20, type);
        Blake2b h0 = new Blake2b(64);
        h0.update(values, 0, values.length);
        addBytes(h0, password);
        addBytes(h0, salt);
        addBytes(h0, secret);
        addBytes(h0, ad);
        byte[] initial = new byte[72];
        byte[] digest64 = h0.doFinal();
        System.arraycopy(digest64, 0, initial, 0, 64);
        for (int lane = 0; lane < lanes; lane++) {
            byte[] seed0 = initial.clone();
            byte[] seed1 = initial.clone();
            seed1[64] = 1;
            putIntLe(seed0, 68, lane);
            putIntLe(seed1, 68, lane);
            byte[] b0 = hashVariable(seed0, BLOCK_SIZE);
            memory[lane * laneLength].fromBytes(b0);
            byte[] b1 = hashVariable(seed1, BLOCK_SIZE);
            memory[lane * laneLength + 1].fromBytes(b1);
        }
    }

    private static void addBytes(Blake2b b, byte[] data) {
        byte[] len = new byte[4];
        putIntLe(len, 0, data == null ? 0 : data.length);
        b.update(len, 0, 4);
        if (data != null && data.length > 0) b.update(data, 0, data.length);
    }

    private static byte[] hashVariable(byte[] input, int outLen) {
        byte[] lenBytes = new byte[4];
        putIntLe(lenBytes, 0, outLen);
        if (outLen <= 64) {
            Blake2b b = new Blake2b(outLen);
            b.update(lenBytes, 0, 4);
            b.update(input, 0, input.length);
            return b.doFinal();
        }
        Blake2b b = new Blake2b(64);
        b.update(lenBytes, 0, 4);
        b.update(input, 0, input.length);
        byte[] v = b.doFinal();
        byte[] out = new byte[outLen];
        System.arraycopy(v, 0, out, 0, 32);
        int pos = 32;
        int r = ((outLen + 31) / 32) - 2;
        for (int i = 2; i <= r; i++) {
            Blake2b next = new Blake2b(64);
            next.update(v, 0, v.length);
            v = next.doFinal();
            System.arraycopy(v, 0, out, pos, 32);
            pos += 32;
        }
        int lastLen = outLen - 32 * r;
        Blake2b last = new Blake2b(lastLen);
        last.update(v, 0, v.length);
        byte[] tail = last.doFinal();
        System.arraycopy(tail, 0, out, pos, lastLen);
        return out;
    }

    private static void fillMemoryBlocks(Block[] memory, Filler filler, int iterations, int lanes,
                                         int laneLength, int segmentLength, int memoryBlocks, int type) {
        Position pos = new Position();
        for (int pass = 0; pass < iterations; pass++) {
            pos.pass = pass;
            for (int slice = 0; slice < SYNC_POINTS; slice++) {
                pos.slice = slice;
                for (int lane = 0; lane < lanes; lane++) {
                    pos.lane = lane;
                    fillSegment(memory, filler, pos, lanes, laneLength, segmentLength, memoryBlocks, type, iterations);
                }
            }
        }
    }

    private static void fillSegment(Block[] memory, Filler filler, Position pos, int lanes, int laneLength,
                                    int segmentLength, int memoryBlocks, int type, int iterations) {
        boolean dataIndependent = type == TYPE_I || (type == TYPE_ID && pos.pass == 0 && pos.slice < SYNC_POINTS / 2);
        int startingIndex = (pos.pass == 0 && pos.slice == 0) ? 2 : 0;
        int currentOffset = pos.lane * laneLength + pos.slice * segmentLength + startingIndex;
        int prevOffset = getPrevOffset(currentOffset, laneLength);
        Block addressBlock = null;
        Block inputBlock = null;
        if (dataIndependent) {
            addressBlock = filler.addressBlock.clear();
            inputBlock = filler.inputBlock.clear();
            inputBlock.v[0] = pos.pass & M32L;
            inputBlock.v[1] = pos.lane & M32L;
            inputBlock.v[2] = pos.slice & M32L;
            inputBlock.v[3] = memoryBlocks & M32L;
            inputBlock.v[4] = iterations & M32L;
            inputBlock.v[5] = type & M32L;
            if (pos.pass == 0 && pos.slice == 0) nextAddresses(filler, inputBlock, addressBlock);
        }
        boolean withXor = pos.pass != 0;
        for (int index = startingIndex; index < segmentLength; index++) {
            long pseudoRandom;
            if (dataIndependent) {
                int addressIndex = index % ADDRESSES_IN_BLOCK;
                if (addressIndex == 0) nextAddresses(filler, inputBlock, addressBlock);
                pseudoRandom = addressBlock.v[addressIndex];
            } else {
                pseudoRandom = memory[prevOffset].v[0];
            }
            int refLane = (int) ((pseudoRandom >>> 32) % lanes);
            if (pos.pass == 0 && pos.slice == 0) refLane = pos.lane;
            int refColumn = getRefColumn(pos, index, pseudoRandom, refLane == pos.lane, laneLength, segmentLength);
            Block prevBlock = memory[prevOffset];
            Block refBlock = memory[laneLength * refLane + refColumn];
            Block currentBlock = memory[currentOffset];
            if (withXor) filler.fillBlockWithXor(prevBlock, refBlock, currentBlock);
            else filler.fillBlock(prevBlock, refBlock, currentBlock);
            prevOffset = currentOffset;
            currentOffset++;
        }
    }

    private static int getPrevOffset(int currentOffset, int laneLength) {
        return currentOffset % laneLength == 0 ? currentOffset + laneLength - 1 : currentOffset - 1;
    }

    private static void nextAddresses(Filler filler, Block inputBlock, Block addressBlock) {
        inputBlock.v[6]++;
        filler.fillBlock(inputBlock, addressBlock);
        filler.fillBlock(addressBlock, addressBlock);
    }

    private static int getRefColumn(Position pos, int index, long pseudoRandom, boolean sameLane,
                                    int laneLength, int segmentLength) {
        int referenceAreaSize;
        int startPosition;
        if (pos.pass == 0) {
            startPosition = 0;
            if (sameLane) referenceAreaSize = pos.slice * segmentLength + index - 1;
            else referenceAreaSize = pos.slice * segmentLength + (index == 0 ? -1 : 0);
        } else {
            startPosition = ((pos.slice + 1) * segmentLength) % laneLength;
            if (sameLane) referenceAreaSize = laneLength - segmentLength + index - 1;
            else referenceAreaSize = laneLength - segmentLength + (index == 0 ? -1 : 0);
        }
        long rel = pseudoRandom & M32L;
        rel = (rel * rel) >>> 32;
        rel = referenceAreaSize - 1 - ((referenceAreaSize * rel) >>> 32);
        return (int) (startPosition + rel) % laneLength;
    }

    private static byte[] digest(Block[] memory, int lanes, int laneLength, int outLen) {
        Block finalBlock = memory[laneLength - 1];
        for (int i = 1; i < lanes; i++) {
            finalBlock.xorWith(memory[i * laneLength + laneLength - 1]);
        }
        byte[] tmp = new byte[BLOCK_SIZE];
        finalBlock.toBytes(tmp);
        return hashVariable(tmp, outLen);
    }

    private static void putIntLe(byte[] b, int off, int v) {
        b[off] = (byte) v;
        b[off + 1] = (byte) (v >>> 8);
        b[off + 2] = (byte) (v >>> 16);
        b[off + 3] = (byte) (v >>> 24);
    }

    private static long getLongLe(byte[] b, int off) {
        return (b[off] & 0xffL) | ((b[off + 1] & 0xffL) << 8) | ((b[off + 2] & 0xffL) << 16)
                | ((b[off + 3] & 0xffL) << 24) | ((b[off + 4] & 0xffL) << 32)
                | ((b[off + 5] & 0xffL) << 40) | ((b[off + 6] & 0xffL) << 48) | ((b[off + 7] & 0xffL) << 56);
    }

    private static void putLongLe(byte[] b, int off, long v) {
        for (int i = 0; i < 8; i++) b[off + i] = (byte) (v >>> (8 * i));
    }

    private static final class Position {
        int pass, slice, lane;
    }

    private static final class Block {
        final long[] v = new long[QWORDS];

        Block clear() {
            java.util.Arrays.fill(v, 0);
            return this;
        }

        void fromBytes(byte[] in) {
            for (int i = 0; i < QWORDS; i++) v[i] = getLongLe(in, i * 8);
        }

        void toBytes(byte[] out) {
            for (int i = 0; i < QWORDS; i++) putLongLe(out, i * 8, v[i]);
        }

        void copy(Block o) {
            System.arraycopy(o.v, 0, v, 0, QWORDS);
        }

        void xor(Block x, Block y) {
            for (int i = 0; i < QWORDS; i++) v[i] = x.v[i] ^ y.v[i];
        }

        void xorWith(Block o) {
            for (int i = 0; i < QWORDS; i++) v[i] ^= o.v[i];
        }

        void xorWith(Block x, Block y) {
            for (int i = 0; i < QWORDS; i++) v[i] ^= x.v[i] ^ y.v[i];
        }
    }

    private static final class Filler {
        final Block R = new Block();
        final Block Z = new Block();
        final Block addressBlock = new Block();
        final Block inputBlock = new Block();

        void clear() {
            R.clear();
            Z.clear();
            addressBlock.clear();
            inputBlock.clear();
        }

        private void applyBlake() {
            for (int i = 0; i < 8; i++) {
                int i16 = 16 * i;
                round(Z, i16, i16 + 1, i16 + 2, i16 + 3, i16 + 4, i16 + 5, i16 + 6, i16 + 7,
                        i16 + 8, i16 + 9, i16 + 10, i16 + 11, i16 + 12, i16 + 13, i16 + 14, i16 + 15);
            }
            for (int i = 0; i < 8; i++) {
                int i2 = 2 * i;
                round(Z, i2, i2 + 1, i2 + 16, i2 + 17, i2 + 32, i2 + 33, i2 + 48, i2 + 49,
                        i2 + 64, i2 + 65, i2 + 80, i2 + 81, i2 + 96, i2 + 97, i2 + 112, i2 + 113);
            }
        }

        void fillBlock(Block y, Block current) {
            Z.copy(y);
            applyBlake();
            current.xor(y, Z);
        }

        void fillBlock(Block x, Block y, Block current) {
            R.xor(x, y);
            Z.copy(R);
            applyBlake();
            current.xor(R, Z);
        }

        void fillBlockWithXor(Block x, Block y, Block current) {
            R.xor(x, y);
            Z.copy(R);
            applyBlake();
            current.xorWith(R, Z);
        }

        private static void round(Block b, int v0, int v1, int v2, int v3, int v4, int v5, int v6, int v7,
                                  int v8, int v9, int v10, int v11, int v12, int v13, int v14, int v15) {
            long[] v = b.v;
            g(v, v0, v4, v8, v12);
            g(v, v1, v5, v9, v13);
            g(v, v2, v6, v10, v14);
            g(v, v3, v7, v11, v15);
            g(v, v0, v5, v10, v15);
            g(v, v1, v6, v11, v12);
            g(v, v2, v7, v8, v13);
            g(v, v3, v4, v9, v14);
        }

        private static void g(long[] v, int a, int b, int c, int d) {
            long va = v[a], vb = v[b], vc = v[c], vd = v[d];
            va += vb + 2 * (va & M32L) * (vb & M32L);
            vd = Long.rotateRight(vd ^ va, 32);
            vc += vd + 2 * (vc & M32L) * (vd & M32L);
            vb = Long.rotateRight(vb ^ vc, 24);
            va += vb + 2 * (va & M32L) * (vb & M32L);
            vd = Long.rotateRight(vd ^ va, 16);
            vc += vd + 2 * (vc & M32L) * (vd & M32L);
            vb = Long.rotateRight(vb ^ vc, 63);
            v[a] = va;
            v[b] = vb;
            v[c] = vc;
            v[d] = vd;
        }
    }
}
