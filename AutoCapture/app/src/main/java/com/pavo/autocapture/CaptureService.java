package com.pavo.autocapture;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.graphics.*;
import android.hardware.display.*;
import android.media.*;
import android.media.projection.*;
import android.os.*;
import android.provider.MediaStore;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.*;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class CaptureService extends Service {
    public static volatile CaptureService instance;
    public static final String ACTION_START="com.pavo.autocapture.START";
    public static final String ACTION_PREPARE="com.pavo.autocapture.PREPARE";
    public static final String ACTION_RESUME="com.pavo.autocapture.RESUME";
    public static final String ACTION_STOP="com.pavo.autocapture.STOP";
    public static final String ACTION_SHUTDOWN="com.pavo.autocapture.SHUTDOWN";
    public static final String ACTION_INTERVAL_CHANGED="com.pavo.autocapture.INTERVAL_CHANGED";
    public static final String EXTRA_RESULT_CODE="resultCode", EXTRA_DATA="projectionData";
    private static final String CHANNEL="autocapture_capture", TAG="AutoCapture";
    private static final int MAX_CAPTURE_ATTEMPTS=5;
    private final Handler handler=new Handler(Looper.getMainLooper());
    // Cropping/compression runs off the main thread; a single worker preserves order and bounds CPU use.
    private final ExecutorService imageProcessor=Executors.newSingleThreadExecutor();
    private final Object cycleToken=new Object();
    private MediaProjection projection;
    private ImageReader reader;
    private VirtualDisplay display;
    private View tapMarker;
    private WindowManager windowManager;
    private WindowManager.LayoutParams tapMarkerParams;
    private boolean tapMarkerAttached;
    private float tapMarkerX, tapMarkerY;
    private String tapMarkerLabel;
    private int tapMarkerAccent;
    private boolean prepared, running, busy, tapDispatchPending;
    private int width,height,density,successfulCaptures;
    private long intervalMs=5000L;

    @Override public void onCreate() { super.onCreate(); instance=this; }

    public static void setTouchIndicatorsVisible(Context context,boolean visible) {
        context.getSharedPreferences("settings",MODE_PRIVATE).edit().putBoolean("touch_indicators_visible",visible).apply();
        CaptureService service=instance;
        if(service!=null && !visible) service.removeTapMarker();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent,int flags,int startId) {
        String action=intent==null?ACTION_START:intent.getAction();
        if (ACTION_SHUTDOWN.equals(action)) { stopSelf(); return START_NOT_STICKY; }
        if (ACTION_INTERVAL_CHANGED.equals(action)) {
            intervalMs=getSharedPreferences("settings",MODE_PRIVATE).getLong("interval",5L)*1000L;
            DiagnosticLog.i(CaptureService.this,"Intervalo actualizado y persistido: "+(intervalMs/1000L)+" segundos");
            // If the cycle is idle in its wait period, replace the pending
            // deadline immediately. If it is busy, the new value is used at
            // the next scheduling point after the current cycle.
            if(running && !busy) {
                handler.removeCallbacksAndMessages(cycleToken);
                postCycle(this::startCycle,intervalMs);
            }
            return START_STICKY;
        }
        if (ACTION_STOP.equals(action)) { pauseCycle(); return START_STICKY; }
        if (ACTION_RESUME.equals(action)) {
            if (!prepared) { DiagnosticLog.e(CaptureService.this,"No hay sesión de captura autorizada; abrí AutoCapture para preparar el permiso"); sendControl(FloatingControlService.ACTION_READY); return START_STICKY; }
            if (!running) { running=true; sendControl(FloatingControlService.ACTION_RUNNING); updateNotification(); postCycle(this::startCycle,100L); }
            return START_STICKY;
        }
        if ((ACTION_PREPARE.equals(action)||ACTION_START.equals(action)) && !prepared) begin(intent);
        return START_STICKY;
    }

    private void begin(Intent intent) {
        NotificationManager nm=getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL,"AutoCapture captura",NotificationManager.IMPORTANCE_LOW));
        PendingIntent stop=PendingIntent.getService(this,10,new Intent(this,CaptureService.class).setAction(ACTION_STOP),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        Notification n=new Notification.Builder(this,CHANNEL).setContentTitle("AutoCapture preparado").setContentText("Usá INICIAR en el control flotante")
            .setSmallIcon(android.R.drawable.ic_menu_camera).addAction(new Notification.Action.Builder(null,"DETENER",stop).build()).build();
        startForeground(10,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        intervalMs=getSharedPreferences("settings",MODE_PRIVATE).getLong("interval",5L)*1000L;
        DisplayMetrics metrics=new DisplayMetrics();
        ((WindowManager)getSystemService(WINDOW_SERVICE)).getDefaultDisplay().getRealMetrics(metrics);
        width=metrics.widthPixels; height=metrics.heightPixels; density=metrics.densityDpi;
        Intent data=intent==null?null:intent.getParcelableExtra(EXTRA_DATA);
        if (data==null) { DiagnosticLog.e(CaptureService.this,"Falta el permiso/dato de MediaProjection"); stopSelf(); return; }
        try {
            MediaProjectionManager manager=(MediaProjectionManager)getSystemService(MEDIA_PROJECTION_SERVICE);
            projection=manager.getMediaProjection(intent.getIntExtra(EXTRA_RESULT_CODE,Activity.RESULT_CANCELED),data);
            if (projection==null) throw new IllegalStateException("MediaProjection no disponible");
            projection.registerCallback(new MediaProjection.Callback() { @Override public void onStop() { stopSelf(); } },handler);
            reader=ImageReader.newInstance(width,height,PixelFormat.RGBA_8888,3);
            display=projection.createVirtualDisplay("AutoCapture",width,height,density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,reader.getSurface(),null,handler);
            if (display==null) throw new IllegalStateException("No se pudo crear VirtualDisplay");
            prepared=true;
            sendControl(FloatingControlService.ACTION_READY);
            updateNotification();
        } catch(Exception e) { DiagnosticLog.e(CaptureService.this,"No se pudo preparar la captura de pantalla",e); stopSelf(); }
    }

    private void postCycle(Runnable task,long delayMs) {
        int generation = cycleGeneration;
        handler.postAtTime(() -> { if (running && generation == cycleGeneration) task.run(); },
            cycleToken, SystemClock.uptimeMillis()+delayMs);
    }
    private int cycleGeneration;

    private void startCycle() {
        if (!prepared || !running || busy) return;
        busy=true;
        sendControl(FloatingControlService.ACTION_HIDE);
        postCycle(this::beginHoldForCycle,350L);
    }

    private void beginHoldForCycle() {
        if (!running || !busy) return;
        float nx=getSharedPreferences("settings",MODE_PRIVATE).getFloat("tap_x",0.75f);
        float ny=getSharedPreferences("settings",MODE_PRIVATE).getFloat("tap_y",0.5f);
        float x=Math.min(width-1f,Math.max(0f,Math.min(1f,nx))*width);
        float y=Math.min(height-1f,Math.max(0f,Math.min(1f,ny))*height);
        TapAccessibilityService tap=TapAccessibilityService.instance;
        if (tap==null || !tap.beginHold(x,y,() -> {
            if (!running || !busy) return;
            DiagnosticLog.i(CaptureService.this,"Android confirmó la continuidad de la pulsación; comienza la captura");
            postCycle(() -> captureAttempt(0),0L);
        },success -> {
            if (!success && running) {
                DiagnosticLog.e(CaptureService.this,"Android canceló la pulsación sostenida durante la captura");
                pauseCycle();
            }
        })) {
            DiagnosticLog.e(CaptureService.this,"No se pudo iniciar la pulsación sostenida; se pausa sin capturar");
            pauseCycle();
            return;
        }
        showPressMarker(x,y,"PRESIONANDO",Color.rgb(255,152,0));
        DiagnosticLog.i(CaptureService.this,"Pulsación iniciada; esperando confirmación de continuidad antes de capturar");
    }

    private void captureAttempt(int attempt) {
        if (!prepared || !running) { busy=false; return; }
        // FLAG_SECURE is not consistently honored for application overlays by every
        // Android 11 capture path. Remove the marker and allow SurfaceFlinger to
        // publish a clean frame before asking MediaProjection for the image.
        hideTapMarkerForCapture();
        postCycle(() -> captureAttemptFrame(attempt),100L);
    }

    private void captureAttemptFrame(int attempt) {
        if (!prepared || !running) { restoreTapMarkerAfterCapture(); busy=false; return; }
        Image image=null;
        Bitmap padded=null, frame=null;
        try {
            image=reader.acquireLatestImage();
            if (image==null) { retryCapture(attempt,"MediaProjection todavía no entregó un frame"); return; }
            Image.Plane plane=image.getPlanes()[0];
            int pixelStride=plane.getPixelStride(), rowStride=plane.getRowStride();
            int paddedWidth=rowStride/pixelStride;
            padded=Bitmap.createBitmap(paddedWidth,height,Bitmap.Config.ARGB_8888);
            padded.copyPixelsFromBuffer(plane.getBuffer());
            frame=Bitmap.createBitmap(padded,0,0,width,height);
        } catch(Exception e) {
            DiagnosticLog.e(CaptureService.this,"Falló la captura (intento "+(attempt+1)+")",e);
        } finally {
            if (image!=null) image.close();
            if (padded!=null&&!padded.isRecycled()) padded.recycle();
            // Restore feedback only after the screenshot pixels have been copied.
            restoreTapMarkerAfterCapture();
        }
        if (frame==null) { retryCapture(attempt,"No se pudo copiar el fotograma de pantalla"); return; }

        // Ownership of frame transfers to the worker. The interaction cycle can
        // now release the hold and continue while crop detection/JPEG encoding runs.
        final Bitmap capturedFrame=frame;
        try {
            imageProcessor.execute(() -> processCapturedFrame(capturedFrame));
            DiagnosticLog.i(CaptureService.this,"Fotograma copiado; recorte y guardado continúan en segundo plano");
            finishCycle();
        } catch(Exception e) {
            if (!capturedFrame.isRecycled()) capturedFrame.recycle();
            DiagnosticLog.e(CaptureService.this,"No se pudo encolar el recorte en segundo plano",e);
            pauseCycle();
        }
    }

    private void processCapturedFrame(Bitmap frame) {
        Bitmap crop=null;
        try {
            Rect bounds=detectImageBounds(frame);
            if(bounds==null) throw new IllegalStateException("No se pudo identificar con seguridad la imagen central; no se guardará");
            crop=Bitmap.createBitmap(frame,bounds.left,bounds.top,bounds.width(),bounds.height());
            DiagnosticLog.i(CaptureService.this,"Imagen detectada automáticamente: x="+bounds.left+" y="+bounds.top+" ancho="+bounds.width()+" alto="+bounds.height()+" de "+width+"x"+height);
            if(!save(crop)) throw new IllegalStateException("El guardado de la zona no se confirmó");
            handler.post(() -> {
                successfulCaptures++;
                updateNotification();
                DiagnosticLog.i(CaptureService.this,"Recorte y guardado en segundo plano completados");
            });
        } catch(Exception e) {
            DiagnosticLog.e(CaptureService.this,"Falló el recorte o guardado en segundo plano",e);
        } finally {
            if(crop!=null&&!crop.isRecycled()) crop.recycle();
            if(!frame.isRecycled()) frame.recycle();
        }
    }

    /**
     * Detects the largest substantial non-black horizontal band in a screen
     * capture. The media in story/status viewers is separated from app chrome
     * by black letterbox areas; its vertical bounds therefore vary per frame.
     * A short gap allowance preserves dark details inside a photo. If no
     * convincing media-sized band exists, return null and do not save or tap.
     */
    private Rect detectImageBounds(Bitmap bitmap) {
        final int w=bitmap.getWidth(), h=bitmap.getHeight();
        if(w<2||h<2) return null;
        final int step=Math.max(1,w/480);
        final int samples=(w+step-1)/step;
        final int minActive=Math.max(3,(int)Math.ceil(samples*0.008d));
        final int bridgeGap=Math.max(2,h/400);
        final int minHeight=Math.max(48,h/20);
        int runStart=-1, lastActive=-1, bestTop=-1, bestBottom=-1;
        int bestHeight=0, runActiveRows=0;
        double bestDensity=0d, runDensity=0d;
        int[] row=new int[w];

        for(int y=0;y<h;y++) {
            bitmap.getPixels(row,0,w,0,y,w,1);
            int active=0;
            for(int x=0;x<w;x+=step) {
                int color=row[x];
                int red=Color.red(color), green=Color.green(color), blue=Color.blue(color);
                int max=Math.max(red,Math.max(green,blue)), min=Math.min(red,Math.min(green,blue));
                int luminance=(299*red+587*green+114*blue)/1000;
                if(luminance>=24 || (max>=28 && max-min>=18)) active++;
            }
            if(active>=minActive) {
                if(runStart<0) runStart=y;
                else if(y-lastActive>bridgeGap+1) {
                    int candidateHeight=lastActive-runStart+1;
                    double density=runActiveRows==0?0d:runDensity/runActiveRows;
                    if(candidateHeight>bestHeight || (candidateHeight==bestHeight && density>bestDensity)) {
                        bestTop=runStart; bestBottom=lastActive+1; bestHeight=candidateHeight; bestDensity=density;
                    }
                    runStart=y; runActiveRows=0; runDensity=0d;
                }
                lastActive=y; runActiveRows++; runDensity+=(double)active/samples;
            }
        }
        if(runStart>=0) {
            int candidateHeight=lastActive-runStart+1;
            double density=runActiveRows==0?0d:runDensity/runActiveRows;
            if(candidateHeight>bestHeight || (candidateHeight==bestHeight && density>bestDensity)) {
                bestTop=runStart; bestBottom=lastActive+1; bestHeight=candidateHeight; bestDensity=density;
            }
        }
        if(bestTop<0 || bestHeight<minHeight) {
            DiagnosticLog.w(CaptureService.this,"Detector automático sin región fiable: mejor banda="+bestHeight+" px; mínimo="+minHeight+" px");
            return null;
        }
        int padding=1;
        return new Rect(0,Math.max(0,bestTop-padding),w,Math.min(h,bestBottom+padding));
    }

    private void retryCapture(int attempt,String reason) {
        DiagnosticLog.w(CaptureService.this,reason);
        if (!running) { busy=false; return; }
        if (attempt+1<MAX_CAPTURE_ATTEMPTS) postCycle(() -> captureAttempt(attempt+1),300L);
        else {
            DiagnosticLog.e(CaptureService.this,"Se agotaron los intentos; se pausa el ciclo sin pulsar");
            pauseCycle();
        }
    }

    private void finishCycle() {
        if (!running) { busy=false; return; }
        TapAccessibilityService tap=TapAccessibilityService.instance;
        if (tap==null) {
            DiagnosticLog.e(CaptureService.this,"Accesibilidad se desconectó antes de soltar la pantalla; se pausa");
            pauseCycle();
            return;
        }
        DiagnosticLog.i(CaptureService.this,"Fotograma capturado; recorte/guardado en segundo plano. Soltando la pantalla antes del toque normal");
        tap.releaseHold(released -> {
            if (!released) {
                DiagnosticLog.e(CaptureService.this,"Android no confirmó la liberación de la pantalla; se pausa sin enviar otro toque");
                pauseCycle();
                return;
            }
            removeTapMarker();
            DiagnosticLog.i(CaptureService.this,"Pulsación sostenida liberada; se cambia al indicador del toque normal");
            if (running) dispatchTapAfterHold();
        });
    }

    private void dispatchTapAfterHold() {
        if (!running) { busy=false; return; }
        // One successful capture authorizes exactly one normal tap, only after
        // Android confirms that the sustained press has been released.
        if (tapDispatchPending) {
            DiagnosticLog.w(CaptureService.this,"Pulsación duplicada bloqueada: ya hay una pulsación pendiente para este ciclo");
            return;
        }
        tapDispatchPending=true;
        float nx=getSharedPreferences("settings",MODE_PRIVATE).getFloat("tap_x",0.75f);
        float ny=getSharedPreferences("settings",MODE_PRIVATE).getFloat("tap_y",0.5f);
        float x=Math.min(width-1f,Math.max(0f,Math.min(1f,nx))*width);
        float y=Math.min(height-1f,Math.max(0f,Math.min(1f,ny))*height);
        showPressMarker(x,y,"TOQUE",Color.RED);
        TapAccessibilityService tap=TapAccessibilityService.instance;
        if (tap==null) {
            tapDispatchPending=false;
            DiagnosticLog.e(CaptureService.this,"Accesibilidad no está conectada; se pausa sin fingir una pulsación");
            removeTapMarker(); pauseCycle(); return;
        }
        final int dispatchGeneration=cycleGeneration;
        postCycle(() -> {
            if (!running || dispatchGeneration!=cycleGeneration || !tapDispatchPending) return;
            DiagnosticLog.i(CaptureService.this,"Enviando única pulsación del ciclo; captura guardada="+successfulCaptures);
            tap.tap(x,y,success -> {
                // Ignore stale callbacks after STOP/RESUME; they must never
                // unlock or alter a newer cycle's tap latch.
                if (dispatchGeneration!=cycleGeneration) {
                    DiagnosticLog.i(CaptureService.this,"Resultado de pulsación antigua ignorado; el ciclo ya cambió");
                    return;
                }
                tapDispatchPending=false;
                removeTapMarker();
                if (!running) { busy=false; return; }
                if (!success) {
                    DiagnosticLog.e(CaptureService.this,"Android no confirmó la pulsación; se pausa el ciclo");
                    pauseCycle(); return;
                }
                DiagnosticLog.i(CaptureService.this,"Pulsación única confirmada por Android");
                busy=false;
                sendControl(FloatingControlService.ACTION_SHOW_CONTROL);
                postCycle(this::startCycle,intervalMs);
            });
        },120L);
    }

    private void pauseCycle() {
        TapAccessibilityService accessibility=TapAccessibilityService.instance;
        if (accessibility!=null) accessibility.releaseHold(ignored -> removeTapMarker());
        else removeTapMarker();
        running=false; busy=false; tapDispatchPending=false; cycleGeneration++;
        handler.removeCallbacksAndMessages(cycleToken);
        sendControl(FloatingControlService.ACTION_READY);
        updateNotification();
    }

    /**
     * Visual feedback for every real press. FLAG_SECURE keeps this overlay out
     * of MediaProjection screenshots while it remains visible to the user.
     */
    private void showPressMarker(float x,float y,String label,int accentColor) {
        removeTapMarker();
        if (!getSharedPreferences("settings",MODE_PRIVATE).getBoolean("touch_indicators_visible",true)) return;
        try {
            windowManager=(WindowManager)getSystemService(WINDOW_SERVICE);
            View marker=new View(this) {
                private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
                @Override protected void onDraw(Canvas canvas) {
                    super.onDraw(canvas);
                    float cx=getWidth()/2f, cy=67f;
                    paint.setStyle(Paint.Style.FILL); paint.setColor(0xDD202124);
                    canvas.drawRoundRect(7f,2f,getWidth()-7f,29f,13f,13f,paint);
                    paint.setColor(Color.WHITE); paint.setTextAlign(Paint.Align.CENTER); paint.setTextSize(15f);
                    paint.setFakeBoldText(true); canvas.drawText(label,cx,21f,paint); paint.setFakeBoldText(false);
                    paint.setStyle(Paint.Style.STROKE); paint.setColor(Color.WHITE); paint.setStrokeWidth(5f);
                    canvas.drawCircle(cx,cy,22f,paint);
                    paint.setColor(accentColor); paint.setStrokeWidth(4f); canvas.drawCircle(cx,cy,15f,paint);
                    canvas.drawLine(cx-29f,cy,cx+29f,cy,paint); canvas.drawLine(cx,cy-29f,cx,cy+29f,paint);
                }
            };
            WindowManager.LayoutParams p=new WindowManager.LayoutParams(112,104,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE|
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN|WindowManager.LayoutParams.FLAG_SECURE,
                PixelFormat.TRANSLUCENT);
            p.gravity=Gravity.TOP|Gravity.LEFT; p.x=Math.round(x-56f); p.y=Math.round(y-52f);
            tapMarker=marker; tapMarkerParams=p; tapMarkerX=x; tapMarkerY=y;
            tapMarkerLabel=label; tapMarkerAccent=accentColor;
            windowManager.addView(marker,p); tapMarkerAttached=true;
            DiagnosticLog.i(CaptureService.this,"Indicador visual mostrado: "+label+" en x="+Math.round(x)+" y="+Math.round(y));
        } catch(Exception e) { DiagnosticLog.e(CaptureService.this,"No se pudo mostrar el indicador de pulsación",e); }
    }

    private void hideTapMarkerForCapture() {
        if (tapMarker==null || !tapMarkerAttached || windowManager==null) return;
        try {
            windowManager.removeView(tapMarker);
            tapMarkerAttached=false;
            DiagnosticLog.i(CaptureService.this,"Indicador PRESIONANDO ocultado temporalmente para excluirlo de la captura");
        } catch(Exception e) { DiagnosticLog.w(CaptureService.this,"No se pudo ocultar el indicador antes de capturar",e); }
    }

    private void restoreTapMarkerAfterCapture() {
        if (tapMarker==null || tapMarkerAttached || windowManager==null || !running ||
            !getSharedPreferences("settings",MODE_PRIVATE).getBoolean("touch_indicators_visible",true)) return;
        try {
            windowManager.addView(tapMarker,tapMarkerParams);
            tapMarkerAttached=true;
            DiagnosticLog.i(CaptureService.this,"Indicador PRESIONANDO restaurado después de copiar el fotograma");
        } catch(Exception e) { DiagnosticLog.w(CaptureService.this,"No se pudo restaurar el indicador después de capturar",e); }
    }

    private void removeTapMarker() {
        if (tapMarker==null) return;
        if (tapMarkerAttached && windowManager!=null) {
            try { windowManager.removeView(tapMarker); } catch(Exception e) { DiagnosticLog.w(CaptureService.this,"No se pudo quitar la marca",e); }
        }
        tapMarker=null; tapMarkerParams=null; tapMarkerAttached=false;
    }

    private boolean save(Bitmap bitmap)throws Exception {
        String name="AutoCapture_"+new SimpleDateFormat("yyyyMMdd_HHmmss_SSS",Locale.US).format(new Date())+".jpg";
        ContentValues values=new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME,name);
        values.put(MediaStore.Images.Media.MIME_TYPE,"image/jpeg");
        values.put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/AutoCapture");
        values.put(MediaStore.Images.Media.IS_PENDING,1);
        android.net.Uri uri=getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values);
        if (uri==null) return false;
        try {
            OutputStream out=getContentResolver().openOutputStream(uri);
            if (out==null) throw new IllegalStateException("No se pudo abrir el destino de la imagen");
            boolean compressed;
            try { compressed=bitmap.compress(Bitmap.CompressFormat.JPEG,94,out); out.flush(); }
            finally { out.close(); }
            if (!compressed) throw new IllegalStateException("La compresión JPEG devolvió false");
            ContentValues ready=new ContentValues(); ready.put(MediaStore.Images.Media.IS_PENDING,0);
            if (getContentResolver().update(uri,ready,null,null)!=1) throw new IllegalStateException("No se pudo publicar la imagen");
            return true;
        } catch(Exception e) { getContentResolver().delete(uri,null,null); throw e; }
    }

    private void updateNotification() {
        String title=running?"AutoCapture está activo":"AutoCapture preparado";
        String message=running?"Capturas guardadas: "+successfulCaptures:"Tocá INICIAR en el control flotante";
        Notification n=new Notification.Builder(this,CHANNEL).setContentTitle(title).setContentText(message)
            .setSmallIcon(android.R.drawable.ic_menu_camera).build();
        getSystemService(NotificationManager.class).notify(10,n);
    }

    private void sendControl(String action) {
        if (!getSharedPreferences("settings",MODE_PRIVATE).getBoolean("floating_control_enabled",false)) return;
        try { startService(new Intent(this,FloatingControlService.class).setAction(action)); }
        catch(Exception e) { DiagnosticLog.w(CaptureService.this,"No se pudo actualizar el control flotante",e); }
    }

    @Override public void onDestroy() {
        if(instance==this) instance=null;
        TapAccessibilityService accessibility=TapAccessibilityService.instance;
        if (accessibility!=null) accessibility.releaseHold(ignored -> { });
        running=false; prepared=false; busy=false; tapDispatchPending=false; cycleGeneration++;
        handler.removeCallbacksAndMessages(cycleToken); removeTapMarker();
        sendControl(FloatingControlService.ACTION_IDLE);
        if (display!=null) display.release();
        if (reader!=null) reader.close();
        if (projection!=null) projection.stop();
        imageProcessor.shutdown();
        super.onDestroy();
    }
}
