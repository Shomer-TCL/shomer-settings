package com.shomer.wallpaperprobe;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.WallpaperManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.Arrays;

/** Disposable Android 11 emulator only. Verifies real platform write and readback semantics,
 * not the production app's permissions (SystemUI keeps its existing identity). */
public class Probe extends Instrumentation {
    private static final int MAIN=WallpaperManager.FLAG_SYSTEM,LOCK=WallpaperManager.FLAG_LOCK;
    private static void require(boolean value,String message){if(!value)throw new IllegalStateException(message);}
    private static byte[] read(InputStream in)throws Exception{
        ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] b=new byte[8192];int n;
        while((n=in.read(b))>=0){if(n==0||out.size()>16_000_000-n)throw new IllegalStateException("oversize");out.write(b,0,n);}
        return out.toByteArray();
    }
    private static byte[] nativeBytes(WallpaperManager w,int flag)throws Exception{
        ParcelFileDescriptor fd=w.getWallpaperFile(flag);if(fd==null)return null;
        try(InputStream in=new ParcelFileDescriptor.AutoCloseInputStream(fd)){return read(in);}
    }
    private byte[] asset(String name)throws Exception{
        try(InputStream in=getTargetContext().getAssets().open("shomer/"+name+".png")){return read(in);}
    }
    private static boolean matches(byte[] a,byte[] b){
        if(a==null||b==null)return false;if(Arrays.equals(a,b))return true;
        Bitmap x=BitmapFactory.decodeByteArray(a,0,a.length),y=BitmapFactory.decodeByteArray(b,0,b.length),scaled=null;
        try{
            if(x==null||y==null||x.getWidth()>2048||x.getHeight()>2048||(long)x.getWidth()*x.getHeight()>4_000_000)return false;
            if(x.getWidth()==y.getWidth()&&x.getHeight()==y.getHeight())return x.sameAs(y);
            if(x.getWidth()!=Math.round(y.getWidth()*(float)x.getHeight()/y.getHeight()))return false;
            scaled=Bitmap.createScaledBitmap(y,x.getWidth(),x.getHeight(),true);return x.sameAs(scaled);
        }finally{if(scaled!=null&&scaled!=y)scaled.recycle();if(x!=null)x.recycle();if(y!=null)y.recycle();}
    }
    private static byte[] rendered(WallpaperManager w,byte[] original)throws Exception{
        int h=w.getDesiredMinimumHeight();require(h>0&&h<=2048,"desired wallpaper height");
        Bitmap source=BitmapFactory.decodeByteArray(original,0,original.length),target=null;
        require(source!=null,"asset");
        try{
            if(h==source.getHeight())return original;
            int width=Math.round(source.getWidth()*(float)h/source.getHeight());require(width>0&&width<=2048&&(long)width*h<=4_000_000,"bounded size");
            target=Bitmap.createScaledBitmap(source,width,h,true);
            ByteArrayOutputStream out=new ByteArrayOutputStream();require(target.compress(Bitmap.CompressFormat.PNG,100,out),"compress");return out.toByteArray();
        }finally{if(target!=null&&target!=source)target.recycle();source.recycle();}
    }
    private static int set(WallpaperManager w,byte[] data,int flag)throws Exception{
        int id=w.setStream(new ByteArrayInputStream(data),null,false,flag);
        require(id>0&&id==w.getWallpaperId(flag),"set did not commit");return id;
    }
    private String test()throws Exception{
        Context c=getTargetContext();
        require(c.checkSelfPermission("android.permission.READ_WALLPAPER_INTERNAL")==PackageManager.PERMISSION_GRANTED,"probe wallpaper read grant");
        WallpaperManager w=WallpaperManager.getInstance(c);
        byte[] outer=asset("outer-light"),lock=asset("lock-dark"),fixed=asset("system-fixed");
        StringBuilder notes=new StringBuilder();
        try{
            int mainId=set(w,outer,MAIN);int lockId=set(w,lock,LOCK);
            byte[] originalMain=nativeBytes(w,MAIN),originalLock=nativeBytes(w,LOCK);
            require(originalMain!=null&&originalLock!=null,"missing distinct snapshot");
            set(w,rendered(w,fixed),MAIN);
            require(w.getWallpaperId(LOCK)==lockId&&Arrays.equals(originalLock,nativeBytes(w,LOCK)),"distinct lock changed");
            boolean fixedMatch=matches(nativeBytes(w,MAIN),fixed);
            require(fixedMatch,"fixed readback not exact after deterministic pre-scale");
            notes.append("desiredHeight=").append(w.getDesiredMinimumHeight()).append("; distinct lock exact; fixed pixel readback=").append(fixedMatch);
            // Re-establish a shared/absent lock fixture, then materialize the original same
            // Shomer default that the existing split marker represents.
            w.clear(LOCK);set(w,outer,MAIN);w.clear(LOCK);
            require(w.getWallpaperId(LOCK)<0&&nativeBytes(w,LOCK)==null,"missing lock fixture not inherited");
            int inheritedMain=w.getWallpaperId(MAIN);byte[] inheritedBytes=nativeBytes(w,MAIN);
            int newLock=set(w,rendered(w,lock),LOCK);byte[] materialized=nativeBytes(w,LOCK);
            require(inheritedMain==w.getWallpaperId(MAIN)&&Arrays.equals(inheritedBytes,nativeBytes(w,MAIN)),"lock write changed outer");
            require(materialized!=null,"missing separate lock");
            boolean defaultMatch=matches(materialized,lock);
            notes.append("; default lock pixel readback=").append(defaultMatch);
            require(defaultMatch,"default lock not pixel-exact after deterministic pre-scale");
            set(w,rendered(w,fixed),MAIN);require(newLock==w.getWallpaperId(LOCK)&&Arrays.equals(materialized,nativeBytes(w,LOCK)),"materialized lock changed");
            require(matches(nativeBytes(w,MAIN),fixed),"inherited fixed readback not exact");
            notes.append("; inherited lock preserved; fixed pixel readback=true");
            return notes.toString();
        }finally{w.clear(LOCK);w.clear(MAIN);}
    }
    @Override public void onCreate(Bundle args){super.onCreate(args);start();}
    @Override public void onStart(){
        Bundle out=new Bundle();String result;
        try{result="NATIVE-WALLPAPER-OK: "+test();}catch(Throwable t){result="NATIVE-WALLPAPER-FAILED: "+t;}
        out.putString(REPORT_KEY_STREAMRESULT,result+"\n");finish(Activity.RESULT_OK,out);
    }
}
