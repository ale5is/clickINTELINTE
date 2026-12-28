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

public class CaptureService extends Service {
    public static final String ACTION_START="com.pavo.autocapture.START";
    public static final String ACTION_PREPARE="com.pavo.autocapture.PREPARE";
    public static final String ACTION_RESUME="com.pavo.autocapture.RESUME";
    public static final String ACTION_STOP="com.pavo.autocapture.STOP";
    public static final String ACTION_SHUTDOWN="com.pavo.autocapture.SHUTDOWN";
    public static final String EXTRA_RESULT_CODE="resultCode", EXTRA_DATA="projectionData";
    private static final String CHANNEL="autocapture_capture", TAG="AutoCapture";
    private static final int MAX_CAPTURE_ATTEMPTS=5;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final Object cycleToken=new Object();
    private MediaProjection projection;
    private ImageReader reader;
    private VirtualDisplay display;
    private View tapMarker;
    private WindowManager windowManager;
    private boolean prepared, running, busy;
    private int width,height,density,successfulCaptures;
    private long intervalMs=5000L;

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent,int flags,int startId) {
        String action=intent==null?ACTION_START:intent.getAction();
        if (ACTION_SHUTDOWN.equals(action)) { stopSelf(); return START_NOT_STICKY; }
        if (ACTION_STOP.equals(action)) { pauseCycle(); return START_STICKY; }
        if (ACTION_RESUME.equals(action)) {
            if (!prepared) { Log.e(TAG,"No hay sesión de captura autorizada; abrí AutoCapture para preparar el permiso"); sendControl(FloatingControlService.ACTION_READY); return START_STICKY; }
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
        if (data==null) { Log.e(TAG,"Falta el permiso/dato de MediaProjection"); stopSelf(); return; }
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
            startService(new Intent(this,CaptureRegionOverlayService.class).setAction(CaptureRegionOverlayService.ACTION_SHOW));
            sendControl(FloatingControlService.ACTION_READY);
            updateNotification();
        } catch(Exception e) { Log.e(TAG,"No se pudo preparar la captura de pantalla",e); stopSelf(); }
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
        startService(new Intent(this,CaptureRegionOverlayService.class).setAction(CaptureRegionOverlayService.ACTION_HIDE));
        postCycle(() -> captureAttempt(0),350L);
    }

    private void captureAttempt(int attempt) {
        if (!prepared || !running) { busy=false; return; }
        Image image=null;
        Bitmap padded=null, frame=null, crop=null;
        try {
            image=reader.acquireLatestImage();
            if (image==null) { retryCapture(attempt,"MediaProjection todavía no entregó un frame"); return; }
            Image.Plane plane=image.getPlanes()[0];
            int pixelStride=plane.getPixelStride(), rowStride=plane.getRowStride();
            int paddedWidth=rowStride/pixelStride;
            padded=Bitmap.createBitmap(paddedWidth,height,Bitmap.Config.ARGB_8888);
            padded.copyPixelsFromBuffer(plane.getBuffer());
            frame=Bitmap.createBitmap(padded,0,0,width,height);
            float[] region=readRegion();
            int left=Math.max(0,Math.min(width-1,Math.round(region[0]*width)));
            int top=Math.max(0,Math.min(height-1,Math.round(region[1]*height)));
            int right=Math.max(left+1,Math.min(width,Math.round(region[2]*width)));
            int bottom=Math.max(top+1,Math.min(height,Math.round(region[3]*height)));
            crop=Bitmap.createBitmap(frame,left,top,right-left,bottom-top);
            Log.i(TAG,"Zona recortada: x="+left+" y="+top+" ancho="+(right-left)+" alto="+(bottom-top)+" de "+width+"x"+height);
        } catch(Exception e) { Log.e(TAG,"Falló la captura o el recorte (intento "+(attempt+1)+")",e); }
        finally {
            if (image!=null) image.close();
            if (padded!=null&&!padded.isRecycled()) padded.recycle();
            if (frame!=null&&!frame.isRecycled()) frame.recycle();
        }
        if (crop==null) { retryCapture(attempt,"No se obtuvo la zona de imagen"); return; }
        boolean saved=false;
        try { saved=save(crop); }
        catch(Exception e) { Log.e(TAG,"No se pudo guardar la captura",e); }
        finally { if (!crop.isRecycled()) crop.recycle(); }
        if (!saved) { retryCapture(attempt,"El guardado de la zona no se confirmó"); return; }
        successfulCaptures++;
        updateNotification();
        startService(new Intent(this,CaptureRegionOverlayService.class).setAction(CaptureRegionOverlayService.ACTION_SHOW));
        finishCycle();
    }

    private float[] readRegion() {
        android.content.SharedPreferences p=getSharedPreferences("settings",MODE_PRIVATE);
        float l=p.getFloat("region_left",0f), t=p.getFloat("region_top",0f);
        float r=p.getFloat("region_right",1f), b=p.getFloat("region_bottom",1f);
        l=Math.max(0f,Math.min(1f,l)); t=Math.max(0f,Math.min(1f,t));
        r=Math.max(l+0.01f,Math.min(1f,r)); b=Math.max(t+0.01f,Math.min(1f,b));
        return new float[]{l,t,r,b};
    }

    private void retryCapture(int attempt,String reason) {
        Log.w(TAG,reason);
        if (!running) { busy=false; return; }
        if (attempt+1<MAX_CAPTURE_ATTEMPTS) postCycle(() -> captureAttempt(attempt+1),300L);
        else {
            Log.e(TAG,"Se agotaron los intentos; se pausa el ciclo sin pulsar");
            startService(new Intent(this,CaptureRegionOverlayService.class).setAction(CaptureRegionOverlayService.ACTION_SHOW));
            pauseCycle();
        }
    }

    private void finishCycle() {
        if (!running) { busy=false; return; }
        float nx=getSharedPreferences("settings",MODE_PRIVATE).getFloat("tap_x",0.75f);
        float ny=getSharedPreferences("settings",MODE_PRIVATE).getFloat("tap_y",0.5f);
        float x=Math.min(width-1f,Math.max(0f,Math.min(1f,nx))*width);
        float y=Math.min(height-1f,Math.max(0f,Math.min(1f,ny))*height);
        showTapMarker(x,y);
        TapAccessibilityService tap=TapAccessibilityService.instance;
        if (tap==null) {
            Log.e(TAG,"Accesibilidad no está conectada; se pausa sin fingir una pulsación");
            removeTapMarker(); pauseCycle(); return;
        }
        postCycle(() -> tap.tap(x,y,success -> {
            removeTapMarker();
            if (!running) { busy=false; return; }
            if (!success) {
                Log.e(TAG,"Android no confirmó la pulsación; se pausa el ciclo");
                pauseCycle(); return;
            }
            busy=false;
            sendControl(FloatingControlService.ACTION_SHOW_CONTROL);
            postCycle(this::startCycle,intervalMs);
        }),120L);
    }

    private void pauseCycle() {
        running=false; busy=false; cycleGeneration++;
        handler.removeCallbacksAndMessages(cycleToken);
        if (prepared) startService(new Intent(this,CaptureRegionOverlayService.class).setAction(CaptureRegionOverlayService.ACTION_SHOW));
        sendControl(FloatingControlService.ACTION_READY);
        updateNotification();
    }

    private void showTapMarker(float x,float y) {
        removeTapMarker();
        try {
            windowManager=(WindowManager)getSystemService(WINDOW_SERVICE);
            View marker=new View(this) {
                private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
                @Override protected void onDraw(Canvas canvas) {
                    super.onDraw(canvas); float cx=getWidth()/2f, cy=getHeight()/2f;
                    paint.setStyle(Paint.Style.STROKE); paint.setColor(Color.WHITE); paint.setStrokeWidth(5f);
                    canvas.drawCircle(cx,cy,19f,paint); paint.setColor(Color.RED); paint.setStrokeWidth(3f);
                    canvas.drawCircle(cx,cy,13f,paint); canvas.drawLine(cx-25f,cy,cx+25f,cy,paint);
                    canvas.drawLine(cx,cy-25f,cx,cy+25f,paint);
                }
            };
            WindowManager.LayoutParams p=new WindowManager.LayoutParams(56,56,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE|
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,PixelFormat.TRANSLUCENT);
            p.gravity=Gravity.TOP|Gravity.LEFT; p.x=Math.round(x-28f); p.y=Math.round(y-28f);
            windowManager.addView(marker,p); tapMarker=marker;
        } catch(Exception e) { Log.e(TAG,"No se pudo mostrar la marca del punto de pulsación",e); }
    }

    private void removeTapMarker() {
        if (tapMarker==null||windowManager==null) return;
        try { windowManager.removeView(tapMarker); } catch(Exception e) { Log.w(TAG,"No se pudo quitar la marca",e); }
        tapMarker=null;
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
        catch(Exception e) { Log.w(TAG,"No se pudo actualizar el control flotante",e); }
    }

    @Override public void onDestroy() {
        running=false; prepared=false; busy=false; cycleGeneration++;
        handler.removeCallbacksAndMessages(cycleToken); removeTapMarker();
        stopService(new Intent(this,CaptureRegionOverlayService.class));
        sendControl(FloatingControlService.ACTION_IDLE);
        if (display!=null) display.release();
        if (reader!=null) reader.close();
        if (projection!=null) projection.stop();
        super.onDestroy();
    }
}
