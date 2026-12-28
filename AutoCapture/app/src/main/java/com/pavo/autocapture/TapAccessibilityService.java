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
    private static final long HOLD_SEGMENT_MS=10000L;
    private static final long HOLD_RENEW_MS=7000L;
    public static volatile TapAccessibilityService instance;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private boolean gestureInFlight;
    private long lastGestureDispatchAt;
    private boolean holdActive;
    private Path holdPath;
    private GestureDescription.StrokeDescription holdStroke;
    private Runnable holdRenewal;
    private Consumer<Boolean> holdFailureCallback;

    @Override public void onAccessibilityEvent(AccessibilityEvent event) { }
    @Override public void onInterrupt() { releaseHold(ignored -> { }); }
    @Override protected void onServiceConnected() { super.onServiceConnected(); instance=this; }

    @Override public void onDestroy() {
        if(instance==this) instance=null;
        handler.removeCallbacksAndMessages(null);
        holdActive=false;
        holdStroke=null;
        holdPath=null;
        super.onDestroy();
    }

    /** Keep one stationary pointer down by continuing the same Android stroke. */
    public boolean beginHold(float x,float y,Consumer<Boolean> failureCallback) {
        if (holdActive || gestureInFlight) {
            Log.e(TAG,"No se inicia la pulsación sostenida: hay otro gesto activo");
            return false;
        }
        holdPath=new Path();
        holdPath.moveTo(x,y);
        holdStroke=new GestureDescription.StrokeDescription(holdPath,0,HOLD_SEGMENT_MS,true);
        holdFailureCallback=failureCallback;
        holdActive=true;
        if (!dispatchHoldSegment(holdStroke)) {
            clearHold();
            return false;
        }
        scheduleHoldRenewal();
        Log.i(TAG,"Pulsación sostenida iniciada en x="+x+" y="+y);
        return true;
    }

    private boolean dispatchHoldSegment(GestureDescription.StrokeDescription stroke) {
        boolean accepted;
        try {
            accepted=dispatchGesture(new GestureDescription.Builder().addStroke(stroke).build(),
                new GestureResultCallback() {
                    @Override public void onCompleted(GestureDescription completed) { }
                    @Override public void onCancelled(GestureDescription cancelled) {
                        if (holdActive && holdStroke==stroke) {
                            Log.e(TAG,"Android canceló un segmento de la pulsación sostenida");
                            failHold();
                        }
                    }
                },null);
        } catch(Exception e) {
            Log.e(TAG,"No se pudo mantener presionada la pantalla",e);
            accepted=false;
        }
        if (!accepted) Log.e(TAG,"Android rechazó un segmento de la pulsación sostenida");
        return accepted;
    }

    private void scheduleHoldRenewal() {
        if (holdRenewal!=null) handler.removeCallbacks(holdRenewal);
        holdRenewal=()->{
            if (!holdActive || holdStroke==null) return;
            GestureDescription.StrokeDescription previous=holdStroke;
            GestureDescription.StrokeDescription next;
            try { next=previous.continueStroke(new Path(holdPath),0,HOLD_SEGMENT_MS,true); }
            catch(Exception e) {
                Log.e(TAG,"No se pudo continuar la pulsación sostenida",e);
                failHold(); return;
            }
            if (!dispatchHoldSegment(next)) { failHold(); return; }
            holdStroke=next;
            scheduleHoldRenewal();
        };
        handler.postDelayed(holdRenewal,HOLD_RENEW_MS);
    }

    public void releaseHold(Consumer<Boolean> callback) {
        if (!holdActive || holdStroke==null) {
            if(callback!=null) callback.accept(true);
            return;
        }
        if (holdRenewal!=null) handler.removeCallbacks(holdRenewal);
        holdRenewal=null;
        GestureDescription.StrokeDescription ending;
        try { ending=holdStroke.continueStroke(new Path(holdPath),0,1L,false); }
        catch(Exception e) {
            Log.e(TAG,"No se pudo preparar la liberación de la pantalla",e);
            clearHold();
            if(callback!=null) callback.accept(false);
            return;
        }
        AtomicBoolean once=new AtomicBoolean(false);
        boolean accepted;
        try {
            accepted=dispatchGesture(new GestureDescription.Builder().addStroke(ending).build(),
                new GestureResultCallback() {
                    @Override public void onCompleted(GestureDescription gesture) {
                        if(once.compareAndSet(false,true)) {
                            clearHold();
                            Log.i(TAG,"Pantalla liberada correctamente");
                            if(callback!=null) callback.accept(true);
                        }
                    }
                    @Override public void onCancelled(GestureDescription gesture) {
                        if(once.compareAndSet(false,true)) {
                            clearHold();
                            Log.e(TAG,"Android canceló la liberación de la pantalla");
                            if(callback!=null) callback.accept(false);
                        }
                    }
                },null);
        } catch(Exception e) {
            Log.e(TAG,"Falló la liberación de la pantalla",e);
            accepted=false;
        }
        if (!accepted && once.compareAndSet(false,true)) {
            clearHold();
            if(callback!=null) callback.accept(false);
        }
    }

    private void failHold() {
        Consumer<Boolean> callback=holdFailureCallback;
        clearHold();
        if(callback!=null) callback.accept(false);
    }

    private void clearHold() {
        if (holdRenewal!=null) handler.removeCallbacks(holdRenewal);
        holdRenewal=null;
        holdActive=false;
        holdStroke=null;
        holdPath=null;
        holdFailureCallback=null;
    }

    public void tap(float x,float y,Consumer<Boolean> callback) {
        if (holdActive) {
            Log.e(TAG,"Pulsación normal bloqueada: la pantalla todavía está presionada");
            if(callback!=null) callback.accept(false);
            return;
        }
        if (gestureInFlight) {
            Log.e(TAG,"Pulsación duplicada bloqueada: ya hay un gesto en curso");
            if(callback!=null) callback.accept(false);
            return;
        }
        long now=android.os.SystemClock.elapsedRealtime();
        if (lastGestureDispatchAt!=0L && now-lastGestureDispatchAt<700L) {
            Log.e(TAG,"Pulsación duplicada bloqueada dentro de la ventana de seguridad de 700 ms");
            if(callback!=null) callback.accept(false);
            return;
        }
        gestureInFlight=true;
        lastGestureDispatchAt=now;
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
        if (once.compareAndSet(false,true)) {
            gestureInFlight=false;
            if(callback!=null) callback.accept(success);
        }
    }
}