package com.pavo.autocapture;
import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.view.accessibility.AccessibilityEvent;

public class TapAccessibilityService extends AccessibilityService {
    public static volatile TapAccessibilityService instance;
    @Override public void onAccessibilityEvent(AccessibilityEvent event) {}
    @Override public void onInterrupt() {}
    @Override protected void onServiceConnected() { super.onServiceConnected(); instance=this; }
    @Override public void onDestroy() { if(instance==this) instance=null; super.onDestroy(); }
    public void tap(float x,float y,Runnable done) {
        Path p=new Path(); p.moveTo(x,y);
        GestureDescription g=new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(p,0,90)).build();
        dispatchGesture(g,new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription d) { if(done!=null) done.run(); }
            @Override public void onCancelled(GestureDescription d) { if(done!=null) done.run(); }
        },null);
    }
}
