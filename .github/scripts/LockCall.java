package com.shomer.test;

/** Run as Settings' own user in the emulator: the same call to Android's lock service as Settings makes, without its checks. */
public class LockCall {
    public static void main(String[] a) {
        try {
            Class<?> c = Class.forName("com.android.internal.widget.LockscreenCredential");
            Object binder = Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, "lock_settings");
            Object service = Class.forName("com.android.internal.widget.ILockSettings$Stub")
                    .getMethod("asInterface", Class.forName("android.os.IBinder")).invoke(null, binder);
            System.out.println("answer: " + Class.forName("com.android.internal.widget.ILockSettings")
                    .getMethod("setLockCredential", c, c, int.class).invoke(service, pin(c, a[0]), pin(c, a[1]), 0));
        } catch (java.lang.reflect.InvocationTargetException e) {
            System.out.println("threw: " + e.getCause());
        } catch (Exception e) {
            System.out.println("couldn't ask: " + e);
        }
        System.exit(0);
    }

    private static Object pin(Class<?> c, String pin) throws Exception {
        return pin.equals("none") ? c.getMethod("createNone").invoke(null)
                : c.getMethod("createPin", CharSequence.class).invoke(null, pin);
    }
}
