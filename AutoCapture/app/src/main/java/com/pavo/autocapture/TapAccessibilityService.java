package com.pavo.autocapture;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

public class TapAccessibilityService extends AccessibilityService {
    private static final String TAG="AutoCapture";
    public static volatile TapAccessibilityService instance;
    private final Handler handler=new Handler(Looper.getMainLooper());
    @Override public void onAccessibilityEvent(AccessibilityEvent event) { }
    @Override public void onInterrupt() { }
    @Override protected void onServiceConnected() { super.onServiceConnected(); instance=this; }
    @Override public void onDestroy() { if(instance==this) instance=null; handler.removeCallbacksAndMessages(null); super.onDestroy(); }

    public void tap(float x,float y,Consumer<Boolean> callback) {
        Path path=new Path(); path.moveTo(x,y);
        GestureDescription gesture=new GestureDescription.Builder()
            .addStroke(new GestureDescription.StrokeDescription(path,0,100)).build();
        AtomicBoolean completed=new AtomicBoolean(false);
        Runnable timeout=()->finish(completed,callback,false);
        handler.postDelayed(timeout,1800L);
        boolean accepted;
        try {
            accepted=dispatchGesture(gesture,new GestureResultCallback() {
                @Override public void onCompleted(GestureDescription d) {
                    handler.removeCallbacks(timeout); finish(completed,callback,true);
                }
                @Override public void onCancelled(GestureDescription d) {
                    Log.w(TAG,"Android canceló la pulsación solicitada");
                    handler.removeCallbacks(timeout); finish(completed,callback,false);
                }
            },null);
        } catch(Exception e) {
            Log.e(TAG,"No se pudo despachar la pulsación",e); accepted=false;
        }
        if (!accepted) {
            Log.w(TAG,"Android rechazó la pulsación solicitada");
            handler.removeCallbacks(timeout); finish(completed,callback,false);
        }
    }
    private void finish(AtomicBoolean once,Consumer<Boolean> callback,boolean success) {
        if (once.compareAndSet(false,true) && callback!=null) callback.accept(success);
    }
}
