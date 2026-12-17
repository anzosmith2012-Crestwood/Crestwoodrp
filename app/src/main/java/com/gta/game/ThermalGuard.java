package com.gta.game;

import android.annotation.TargetApi;
import android.content.Context;
import android.os.Build;
import android.os.PowerManager;

public class ThermalGuard {
    public interface Callback { void onStatus(int status); }

    private final Context ctx;
    private final Callback cb;
    private volatile int last = 0;
    private Object listener;

    public ThermalGuard(Context ctx, Callback cb) {
        this.ctx = ctx;
        this.cb = cb;
    }

    public void start() {
        if (Build.VERSION.SDK_INT < 29) return;
        try { startImpl(); } catch (Throwable ignored) { }
    }

    @TargetApi(29)
    private void startImpl() {
        PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
        if (pm == null) return;
        PowerManager.OnThermalStatusChangedListener l = s -> {
            last = s;
            try { cb.onStatus(s); } catch (Throwable ignored) { }
        };
        listener = l;
        pm.addThermalStatusListener(l);
        last = pm.getCurrentThermalStatus();
        cb.onStatus(last);
    }

    public void stop() {
        if (Build.VERSION.SDK_INT < 29) return;
        try { stopImpl(); } catch (Throwable ignored) { }
    }

    @TargetApi(29)
    private void stopImpl() {
        PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
        if (pm != null && listener != null) {
            pm.removeThermalStatusListener((PowerManager.OnThermalStatusChangedListener) listener);
        }
        listener = null;
    }

    public void resend() {
        try { cb.onStatus(last); } catch (Throwable ignored) { }
    }
}
