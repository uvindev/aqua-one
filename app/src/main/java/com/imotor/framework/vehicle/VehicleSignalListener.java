package com.imotor.framework.vehicle;

/** Compile-time stub (see VehicleManager). The player's real class loads first at runtime. */
public abstract class VehicleSignalListener {
    public void onVehicleSignal(int signal, boolean on) { }
    public void onIntVehicleSignal(int signal, int value) { }
    public void onDoubleVehicleSignal(int signal, double value) { }
    public void onStringVehicleSignal(int signal, String value) { }
}
