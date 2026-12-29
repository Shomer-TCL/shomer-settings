package com.shomer.settings;

import java.lang.reflect.Method;

/** Narrow, on-demand read-only check. No stored results, logs, network or brightness writes. */
public final class CoverBrightnessCheck {
    private CoverBrightnessCheck() {}
    static final class Panel {
        final int id, type, ordinal;
        final Object token;
        final Boolean supported;
        Panel(int id, int type, int ordinal, Object token, Boolean supported) {
            this.id=id; this.type=type; this.ordinal=ordinal;
            this.token=token; this.supported=supported;
        }
    }
    static String result(Panel[] panels, int physicalCount) {
        // Android 11 TYPE_INTERNAL = 1. No hardcoded cover identity or physical ID.
        if (physicalCount != 2 || panels==null || panels.length!=2) return "Panel not confirmed";
        Panel inner=null, cover=null;
        for (Panel p:panels) {
            if(p==null || p.type!=1 || p.ordinal<0 || p.ordinal>=physicalCount || p.token==null)
                return "Panel not confirmed";
            if(p.id==0 && inner==null) inner=p;
            else if(p.id!=0 && cover==null) cover=p;
            else return "Panel not confirmed";
        }
        if(inner==null || cover==null || inner.ordinal==cover.ordinal || inner.token.equals(cover.token))
            return "Panel not confirmed";
        if(cover.supported==null) return "Check unavailable";
        return cover.supported ? "Panel reports support" : "Panel reports no support";
    }
    public static String check() {
        try {
            Class<?> sm=Class.forName("android.os.ServiceManager");
            Class<?> idm=Class.forName("android.hardware.display.IDisplayManager");
            Class<?> stub=Class.forName("android.hardware.display.IDisplayManager$Stub");
            Class<?> sc=Class.forName("android.view.SurfaceControl");
            Class<?> info=Class.forName("android.view.DisplayInfo");
            Class<?> physical=Class.forName("android.view.DisplayAddress$Physical");
            Class<?> binder=Class.forName("android.os.IBinder");
            Object service=sm.getMethod("getService",String.class).invoke(null,"display");
            if(service==null) return "Check unavailable";
            Object mgr=stub.getMethod("asInterface",binder).invoke(null,service);
            if(mgr==null) return "Check unavailable";
            int[] logical=(int[])idm.getMethod("getDisplayIds").invoke(mgr);
            long[] physicalIds=(long[])sc.getMethod("getPhysicalDisplayIds").invoke(null);
            if(logical==null || physicalIds==null) return "Check unavailable";
            if(logical.length!=2 || physicalIds.length!=2) return "Panel not confirmed";
            Method getDisplay=idm.getMethod("getDisplayInfo",int.class);
            Method getPhysicalId=physical.getMethod("getPhysicalDisplayId");
            Method getToken=sc.getMethod("getPhysicalDisplayToken",long.class);
            Method supports=sc.getMethod("getDisplayBrightnessSupport",binder);
            Panel[] panels=new Panel[logical.length];
            for(int i=0;i<logical.length;i++) {
                Object d=getDisplay.invoke(mgr,logical[i]);
                if(d==null) return "Panel not confirmed";
                Object address=info.getField("address").get(d);
                int type=info.getField("type").getInt(d);
                if(type!=1 || !physical.isInstance(address)) return "Panel not confirmed";
                long pid=((Number)getPhysicalId.invoke(address)).longValue();
                int index=-1;
                for(int q=0;q<physicalIds.length;q++) if(physicalIds[q]==pid) index=q;
                if(index<0) return "Panel not confirmed";
                Object token=getToken.invoke(null,pid);
                Boolean capability=null;
                if(logical[i]!=0 && token!=null) {
                    try { capability=(Boolean)supports.invoke(null,token); }
                    catch(ReflectiveOperationException | ClassCastException ignored) {}
                }
                panels[i]=new Panel(logical[i],type,index,token,capability);
            }
            return result(panels,physicalIds.length);
        } catch(ReflectiveOperationException | RuntimeException | LinkageError denied) {
            return "Check unavailable";
        }
    }
}
