package com.ssrtvb.tiktoklivetranslate.composer;

import android.content.DialogInterface;
import android.os.Bundle;
import android.view.View;

import java.lang.reflect.Method;
import java.util.Arrays;

/** Exact 48.3.3 lifecycle signatures that bracket native composer draft restoration. */
public final class NativeDraftCallbacks {
    private NativeDraftCallbacks() { }

    public static boolean restores(Method method) {
        return method.getReturnType() == void.class
                && method.getName().equals("onViewCreated")
                && Arrays.equals(method.getParameterTypes(), new Class<?>[]{View.class, Bundle.class});
    }

    public static boolean closes(Method method) {
        if (method.getReturnType() != void.class) return false;
        if (method.getName().equals("onDestroyView")) return method.getParameterTypes().length == 0;
        return method.getName().equals("onDismiss")
                && Arrays.equals(method.getParameterTypes(), new Class<?>[]{DialogInterface.class});
    }
}
