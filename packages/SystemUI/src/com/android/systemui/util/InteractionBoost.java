/*
 * Copyright (C) 2026 The LunarisAOSP Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.util;

import android.content.Context;
import android.hardware.power.Boost;
import android.os.IPowerManager;
import android.os.RemoteException;
import android.os.ServiceManager;
import android.util.Log;
import android.util.Singleton;

/**
 * Requests a power HAL interaction boost from SystemUI. PowerManagerInternal is only reachable
 * inside system_server, so this goes through the power service binder (SystemUI holds
 * DEVICE_POWER).
 */
public final class InteractionBoost {
    private static final String TAG = "InteractionBoost";

    private static final Singleton<IPowerManager> POWER_MANAGER = new Singleton<>() {
        @Override
        protected IPowerManager create() {
            return IPowerManager.Stub.asInterface(
                    ServiceManager.getService(Context.POWER_SERVICE));
        }
    };

    private InteractionBoost() {}

    public static void request(int durationMs) {
        IPowerManager powerManager = POWER_MANAGER.get();
        if (powerManager == null) {
            return;
        }
        try {
            powerManager.setPowerBoost(Boost.INTERACTION, durationMs);
        } catch (RemoteException e) {
            Log.w(TAG, "Unable to request interaction boost", e);
        }
    }
}
