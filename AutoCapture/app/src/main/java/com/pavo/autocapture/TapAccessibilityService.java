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
    public static volatile TapAccessibilityService instance;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private boolean gestureInFlight;
    private long lastGestureDispatchAt;
    private boolean holdActive;
    private boolean holdDispatchPending;
    private boolean holdReleaseRequested;
    private Path holdPath;
    private GestureDescription.StrokeDescription holdStroke;
    private Consumer<Boolean> holdFailureCallback;
    private Consumer<Boolean> holdReleaseCallback;

    @Override public void onAccessibilityEvent(AccessibilityEvent event) { }
    @Override public void onInterrupt() { releaseHold(ignored -> { }); }
    @Override protected void onServiceConnected() { super.onServiceConnected(); instance=this; }

    @Override public void onDestroy() {
        if(instance==this) instance=null;
        handler.removeCallbacksAndMessages(null);
        holdActive=false;
        holdDispatchPending=false;
        holdStroke=null;
        holdPath=null;
        super.onDestroy();
    }

    /** Start a stationary touch. Each continuation is dispatched only after the
     * previous segment completes, so dispatchGesture cannot cancel an active segment. */
    public boolean beginHold(float x,float y,Consumer<Boolean> failureCallback) {
        if (holdActive || gestureInFlight) {
            Log.e(TAG,"No se inicia la pulsación sostenida: hay otro gesto activo");
            return false;
        }
        holdPath=new Path();
        holdPath.moveTo(x,y);
        holdStroke=new GestureDescription.StrokeDescription(holdPath,0,HOLD_SEGMENT_MS,true);
        holdFailureCallback=failureCallback;
        holdReleaseCallback=null;
        holdReleaseRequested=false;
        holdActive=true;
        if (!dispatchHoldSegment(holdStroke)) {
            clearHold();
            return false;
        }
        Log.i(TAG,"Pulsación sostenida iniciada en x="+x+" y="+y);
        return true;
    }

    private boolean dispatchHoldSegment(GestureDescription.StrokeDescription stroke) {
        holdDispatchPending=true;
        boolean accepted;
        try {
            accepted=dispatchGesture(new GestureDescription.Builder().addStroke(stroke).build(),
                new GestureResultCallback() {
                    @Override public void onCompleted(GestureDescription completed) {
                        if (!holdActive || holdStroke!=stroke) return;
                        holdDispatchPending=false;
                        Log.i(TAG,"Segmento de pulsación completado; el contacto continúa activo");
                        if (holdReleaseRequested) dispatchReleaseSegment(stroke);
                        else dispatchNextHoldSegment(stroke);
                    }
                    @Override public void onCancelled(GestureDescription cancelled) {
                        if (holdActive && holdStroke==stroke) {
                            holdDispatchPending=false;
                            Log.e(TAG,"Android canceló un segmento de la pulsación sostenida");
                            failHold();
                        }
                    }
                },null);
        } catch(Exception e) {
            Log.e(TAG,"No se pudo mantener presionada la pantalla",e);
            accepted=false;
        }
        if (!accepted) {
            holdDispatchPending=false;
            Log.e(TAG,"Android rechazó un segmento de la pulsación sostenida");
        }
        return accepted;
    }

    private void dispatchNextHoldSegment(GestureDescription.StrokeDescription previous) {
        if (!holdActive || holdReleaseRequested || holdStroke!=previous) return;
        try {
            GestureDescription.StrokeDescription next=
                previous.continueStroke(new Path(holdPath),0,HOLD_SEGMENT_MS,true);
            holdStroke=next;
            if (!dispatchHoldSegment(next)) failHold();
        } catch(Exception e) {
            Log.e(TAG,"No se pudo continuar la pulsación sostenida",e);
            failHold();
        }
    }

    public void releaseHold(Consumer<Boolean> callback) {
        if (!holdActive || holdStroke==null) {
            if(callback!=null) callback.accept(true);
            return;
        }
        if (holdReleaseRequested) {
            Log.w(TAG,"La liberación ya está solicitada; no se duplica");
            return;
        }
        holdReleaseRequested=true;
        holdReleaseCallback=callback;
        Log.i(TAG,"Liberación solicitada; se espera a que termine el segmento activo");
        if (!holdDispatchPending) dispatchReleaseSegment(holdStroke);
    }

    private void dispatchReleaseSegment(GestureDescription.StrokeDescription previous) {
        if (!holdActive || holdStroke!=previous) return;
        GestureDescription.StrokeDescription ending;
        try { ending=previous.continueStroke(new Path(holdPath),0,1L,false); }
        catch(Exception e) {
            Log.e(TAG,"No se pudo preparar la liberación de la pantalla",e);
            failHold();
            return;
        }
        holdStroke=ending;
        holdDispatchPending=true;
        boolean accepted;
        try {
            accepted=dispatchGesture(new GestureDescription.Builder().addStroke(ending).build(),
                new GestureResultCallback() {
                    @Override public void onCompleted(GestureDescription gesture) {
                        if (!holdActive || holdStroke!=ending) return;
                        holdDispatchPending=false;
                        Consumer<Boolean> callback=holdReleaseCallback;
                        clearHold();
                        Log.i(TAG,"Pantalla liberada correctamente");
                        if(callback!=null) callback.accept(true);
                    }
                    @Override public void onCancelled(GestureDescription gesture) {
                        if (!holdActive || holdStroke!=ending) return;
                        holdDispatchPending=false;
                        Log.e(TAG,"Android canceló la liberación de la pantalla");
                        failHold();
                    }
                },null);
        } catch(Exception e) {
            Log.e(TAG,"Falló la liberación de la pantalla",e);
            accepted=false;
        }
        if (!accepted) {
            holdDispatchPending=false;
            failHold();
        }
    }

    private void failHold() {
        Consumer<Boolean> failure=holdFailureCallback;
        Consumer<Boolean> release=holdReleaseCallback;
        clearHold();
        if(failure!=null) failure.accept(false);
        if(release!=null) release.accept(false);
    }

    private void clearHold() {
        holdActive=false;
        holdDispatchPending=false;
        holdReleaseRequested=false;
        holdStroke=null;
        holdPath=null;
        holdFailureCallback=null;
        holdReleaseCallback=null;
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
