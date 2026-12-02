package com.imotor.framework.vehicle;

import android.content.Context;

/**
 * Compile-time stub of the player's vehicle service API (iMotor framework, in the player's boot classpath; seen in
 * com.clw.vehicleinfos, decompiled 2026-12-01). At runtime the player's real class loads first (parent-first class
 * loading); anywhere else these throw, and CarBus switches itself off. Only the members Aqua One calls.
 */
public class VehicleManager {
    public static final int SIGNAL_GPS_SPEED = 1000;
    public static final int SIGNAL_VEHICLE_SPEED = 1001;

    VehicleManager() { throw new RuntimeException("Stub!"); }
    public static VehicleManager getInstance(Context context) { throw new RuntimeException("Stub!"); }
    public void registerSignalListener(VehicleSignalListener listener) { throw new RuntimeException("Stub!"); }
    public void unregisterSignalListener(VehicleSignalListener listener) { throw new RuntimeException("Stub!"); }
}
