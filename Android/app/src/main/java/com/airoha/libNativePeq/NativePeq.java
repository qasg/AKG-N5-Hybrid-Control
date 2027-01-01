package com.airoha.libNativePeq;

public final class NativePeq {
    private NativePeq() {}

    public static native void setParam(int thread, double rate, int bands, int option1, int option2, int limit);
    public static native void setPeqPoint(int thread, int band, double frequency, double gain, double bandwidth);
    public static native int generateCofe(int thread);
    public static native int changeRescaleCofe(int thread, double masterGain);
    public static native int getCofeCount(int thread);
    public static native short[] getCofeParam(int thread);
    public static native void destroy(int thread);
}
