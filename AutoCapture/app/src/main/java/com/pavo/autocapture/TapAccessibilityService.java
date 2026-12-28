package com.pavo.autocapture;
import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;
import java.util.concurrent.atomic.AtomicBoolean;
public class TapAccessibilityService extends AccessibilityService {
    private static final String TAG="AutoCapture";
    public static volatile TapAccessibilityService instance;
    private final Handler handler=new Handler(Looper.getMainLooper());
    @Override public void onAccessibilityEvent(AccessibilityEvent event){}
    @Override public void onInterrupt(){}
    @Override protected void onServiceConnected(){super.onServiceConnected();instance=this;}
    @Override public void onDestroy(){if(instance==this)instance=null;handler.removeCallbacksAndMessages(null);super.onDestroy();}
    public void tap(float x,float y,Runnable done){
        Path path=new Path();path.moveTo(x,y);
        GestureDescription gesture=new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(path,0,100)).build();
        AtomicBoolean completed=new AtomicBoolean(false);
        Runnable finish=()->{if(completed.compareAndSet(false,true)&&done!=null)done.run();};
        handler.postDelayed(finish,2200L);boolean accepted;
        try{
            accepted=dispatchGesture(gesture,new GestureResultCallback(){
                @Override public void onCompleted(GestureDescription d){handler.removeCallbacks(finish);finish.run();}
                @Override public void onCancelled(GestureDescription d){Log.w(TAG,"Android canceló el toque solicitado");handler.removeCallbacks(finish);finish.run();}
            },null);
        }catch(Exception e){Log.e(TAG,"No se pudo despachar el toque",e);accepted=false;}
        if(!accepted){Log.w(TAG,"Android rechazó el toque solicitado");handler.removeCallbacks(finish);finish.run();}
    }
}