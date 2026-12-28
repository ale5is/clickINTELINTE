package com.pavo.autocapture;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;

public class TapAccessibilityService extends AccessibilityService {
    private static final String TAG="AutoCapture";
    public static volatile TapAccessibilityService instance;

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {}
    @Override public void onInterrupt() {}

    @Override protected void onServiceConnected() {
        super.onServiceConnected();
        instance=this;
    }

    @Override public void onDestroy() {
        if(instance==this) instance=null;
        super.onDestroy();
    }

    public void tap(float x,float y,Runnable done) {
        Path path=new Path();
        path.moveTo(x,y);
        GestureDescription gesture=new GestureDescription.Builder()
            .addStroke(new GestureDescription.StrokeDescription(path,0,90))
            .build();
        boolean accepted;
        try {
            accepted=dispatchGesture(gesture,new GestureResultCallback() {
                @Override public void onCompleted(GestureDescription description) {
                    if(done!=null) done.run();
                }
                @Override public void onCancelled(GestureDescription description) {
                    Log.w(TAG,"Android canceló el toque solicitado");
                    if(done!=null) done.run();
                }
            },null);
        } catch(Exception e) {
            Log.e(TAG,"No se pudo despachar el toque",e);
            accepted=false;
        }
        if(!accepted) {
            Log.w(TAG,"Android rechazó el toque; se continuará sin bloquear el ciclo");
            if(done!=null) done.run();
        }
    }
}
