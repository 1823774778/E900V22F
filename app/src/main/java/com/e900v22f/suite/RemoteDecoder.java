package com.e900v22f.suite;

/** 20 ms of G.722.1 per frame. Only the single capture worker uses this decoder. */
final class RemoteDecoder {
    static { System.loadLibrary("e900voice"); }
    private RemoteDecoder() {}
    static native void reset();
    // 1 real frame, 0 concealed frame, -1 invalid arguments or damaged frame.
    static native int decode(byte[] frame, short[] pcm);
}
