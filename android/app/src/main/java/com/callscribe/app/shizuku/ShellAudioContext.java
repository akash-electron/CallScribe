package com.callscribe.app.shizuku;

import android.app.Application;
import android.app.Instrumentation;
import android.content.AttributionSource;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.ApplicationInfo;
import android.os.Build;
import android.os.Process;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;

/** Shell attribution for app_process, following scrcpy's documented audio/context approach. */
public final class ShellAudioContext extends ContextWrapper {
    public static final String PACKAGE = "com.android.shell";

    private ShellAudioContext(Context base) { super(base); }

    public static ShellAudioContext create() throws Exception {
        if (Process.myUid() != 2000) throw new SecurityException("Start Shizuku with ADB / Wireless debugging (shell uid 2000)");
        Class<?> threadClass = Class.forName("android.app.ActivityThread");
        Object thread = threadClass.getMethod("currentActivityThread").invoke(null);
        if (thread == null) thread = threadClass.getMethod("systemMain").invoke(null);
        Context system = (Context) threadClass.getMethod("getSystemContext").invoke(thread);
        ShellAudioContext context = new ShellAudioContext(system.createPackageContext(PACKAGE, 0));

        // Before Android 12 AudioRecord resolves attribution through ActivityThread, not Builder.setContext.
        Class<?> bindClass = Class.forName("android.app.ActivityThread$AppBindData");
        Field boundField = threadClass.getDeclaredField("mBoundApplication");
        boundField.setAccessible(true);
        Object bound = boundField.get(thread);
        if (bound == null) {
            Constructor<?> constructor = bindClass.getDeclaredConstructor();
            constructor.setAccessible(true);
            bound = constructor.newInstance();
            boundField.set(thread, bound);
        }
        Field infoField = bindClass.getDeclaredField("appInfo");
        infoField.setAccessible(true);
        ApplicationInfo info = new ApplicationInfo(context.getApplicationInfo());
        info.packageName = PACKAGE;
        info.uid = 2000;
        infoField.set(bound, info);
        Field initialField = threadClass.getDeclaredField("mInitialApplication");
        initialField.setAccessible(true);
        Application application = Instrumentation.newApplication(Application.class, context);
        initialField.set(thread, application);
        return context;
    }

    @Override public String getPackageName() { return PACKAGE; }
    @Override public String getOpPackageName() { return PACKAGE; }
    @Override public Context getApplicationContext() { return this; }
    @Override public Context createPackageContext(String packageName, int flags) { return this; }
    @Override public int getDeviceId() { return 0; }

    @Override public AttributionSource getAttributionSource() {
        if (Build.VERSION.SDK_INT < 31) return super.getAttributionSource();
        return new AttributionSource.Builder(2000).setPackageName(PACKAGE).build();
    }
}
