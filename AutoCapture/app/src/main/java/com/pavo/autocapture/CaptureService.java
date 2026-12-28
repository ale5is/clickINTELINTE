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
import android.provider.Settings;
import android.util.Log;
import android.view.*;
import android.widget.Button;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.*;

public class CaptureService extends Service {
    public static final String ACTION_START="com.pavo.autocapture.START";
    public static final String ACTION_STOP="com.pavo.autocapture.STOP";
    public static final String EXTRA_RESULT_CODE="resultCode", EXTRA_DATA="projectionData";
    private static final String CHANNEL="autocapture";
    private static final String TAG="AutoCapture";
    private static final int MAX_CAPTURE_ATTEMPTS=5;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private MediaProjection projection;
    private ImageReader reader;
    private VirtualDisplay display;
    private View stopView;
    private WindowManager wm;
    private boolean running,busy;
    private int width,height,density,successfulCaptures;
    private long intervalMs=5000;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i,int flags,int id) {
        if(i!=null && ACTION_STOP.equals(i.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if(i!=null && ACTION_START.equals(i.getAction()) && !running) begin(i);
        return START_NOT_STICKY;
    }

    private void begin(Intent i) {
        NotificationManager nm=getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL,"AutoCapture",NotificationManager.IMPORTANCE_LOW));
        PendingIntent pi=PendingIntent.getService(this,1,
            new Intent(this,CaptureService.class).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        Notification n=new Notification.Builder(this,CHANNEL)
            .setContentTitle("AutoCapture activo")
            .setContentText("Preparando captura")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .addAction(new Notification.Action.Builder(null,"DETENER",pi).build())
            .build();
        startForeground(10,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);

        intervalMs=getSharedPreferences("settings",MODE_PRIVATE).getLong("interval",5)*1000L;
        width=getResources().getDisplayMetrics().widthPixels;
        height=getResources().getDisplayMetrics().heightPixels;
        density=getResources().getDisplayMetrics().densityDpi;
        Intent data=i.getParcelableExtra(EXTRA_DATA);
        if(data==null) { Log.e(TAG,"Falta el permiso/dato de MediaProjection"); stopSelf(); return; }

        try {
            MediaProjectionManager m=(MediaProjectionManager)getSystemService(MEDIA_PROJECTION_SERVICE);
            projection=m.getMediaProjection(i.getIntExtra(EXTRA_RESULT_CODE,Activity.RESULT_CANCELED),data);
            if(projection==null) throw new IllegalStateException("MediaProjection no disponible");
            reader=ImageReader.newInstance(width,height,PixelFormat.RGBA_8888,3);
            display=projection.createVirtualDisplay("AutoCapture",width,height,density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,reader.getSurface(),null,handler);
            if(display==null) throw new IllegalStateException("No se pudo crear VirtualDisplay");
            projection.registerCallback(new MediaProjection.Callback() {
                @Override public void onStop() { stopSelf(); }
            },handler);
            running=true;
            showStop();
            handler.postDelayed(this::startCycle,900);
        } catch(Exception e) {
            Log.e(TAG,"No se pudo iniciar la captura de pantalla",e);
            stopSelf();
        }
    }

    private void showStop() {
        if(!Settings.canDrawOverlays(this)||stopView!=null) return;
        try {
            wm=(WindowManager)getSystemService(WINDOW_SERVICE);
            Button b=new Button(this);
            b.setText("DETENER");
            b.setTextColor(Color.WHITE);
            b.setBackgroundColor(0xFFD32F2F);
            b.setOnClickListener(v->stopSelf());
            WindowManager.LayoutParams p=new WindowManager.LayoutParams(-2,-2,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
            p.gravity=Gravity.TOP|Gravity.END;
            p.x=12; p.y=140;
            wm.addView(b,p);
            stopView=b;
        } catch(Exception e) {
            Log.e(TAG,"No se pudo mostrar el botón flotante; la notificación sigue permitiendo detener",e);
        }
    }

    private void startCycle() {
        if(!running||busy) return;
        busy=true;
        if(stopView!=null) stopView.setVisibility(View.INVISIBLE);
        // Give WindowManager time to remove the floating control from the captured frame.
        handler.postDelayed(()->captureAttempt(0),350);
    }

    private void captureAttempt(int attempt) {
        if(!running) { finishCycle(false); return; }
        Image image=null;
        Bitmap frame=null;
        Bitmap crop=null;
        try {
            image=reader.acquireLatestImage();
            if(image==null) {
                retryCapture(attempt,"MediaProjection todavía no entregó un frame");
                return;
            }
            Image.Plane plane=image.getPlanes()[0];
            int pixelStride=plane.getPixelStride();
            int rowStride=plane.getRowStride();
            int paddedWidth=rowStride/pixelStride;
            Bitmap padded=Bitmap.createBitmap(paddedWidth,height,Bitmap.Config.ARGB_8888);
            padded.copyPixelsFromBuffer(plane.getBuffer());
            frame=Bitmap.createBitmap(padded,0,0,width,height);
            padded.recycle();

            int[] bounds=findBounds(frame);
            crop=Bitmap.createBitmap(frame,bounds[0],bounds[1],
                bounds[2]-bounds[0],bounds[3]-bounds[1]);
        } catch(Exception e) {
            Log.e(TAG,"Falló la captura o el recorte (intento "+(attempt+1)+")",e);
        } finally {
            if(image!=null) image.close();
            if(frame!=null&&!frame.isRecycled()) frame.recycle();
        }

        if(crop==null) {
            retryCapture(attempt,"No se obtuvo una imagen recortada");
            return;
        }
        boolean saved=false;
        try { saved=save(crop); }
        catch(Exception e) { Log.e(TAG,"No se pudo guardar la captura",e); }
        finally { if(!crop.isRecycled()) crop.recycle(); }

        if(!saved) {
            retryCapture(attempt,"El guardado no se confirmó");
            return;
        }

        successfulCaptures++;
        updateNotification();
        finishCycle(true);
    }

    private void retryCapture(int attempt,String reason) {
        Log.w(TAG,reason);
        if(!running) { finishCycle(false); return; }
        if(attempt+1<MAX_CAPTURE_ATTEMPTS) {
            handler.postDelayed(()->captureAttempt(attempt+1),220);
        } else {
            Log.e(TAG,"Se agotaron los intentos; se omite el toque para evitar avanzar sin captura guardada");
            finishCycle(false);
        }
    }

    private void finishCycle(boolean captureSucceeded) {
        if(stopView!=null) stopView.setVisibility(View.VISIBLE);
        if(!running) { busy=false; return; }
        if(!captureSucceeded) {
            busy=false;
            handler.postDelayed(this::startCycle,intervalMs);
            return;
        }
        TapAccessibilityService tapService=TapAccessibilityService.instance;
        if(tapService==null) {
            Log.e(TAG,"Accesibilidad no está conectada; se omite el toque");
            busy=false;
            handler.postDelayed(this::startCycle,intervalMs);
            return;
        }
        tapService.tap(width*0.75f,height*0.5f,()->{
            if(!running) { busy=false; return; }
            busy=false;
            handler.postDelayed(this::startCycle,intervalMs);
        });
    }

    private void updateNotification() {
        Notification n=new Notification.Builder(this,CHANNEL)
            .setContentTitle("AutoCapture activo")
            .setContentText("Capturas guardadas: "+successfulCaptures)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .build();
        getSystemService(NotificationManager.class).notify(10,n);
    }

    private int[] findBounds(Bitmap bm) {
        int w=bm.getWidth(),h=bm.getHeight();
        java.util.function.IntPredicate row=y->{
            int dark=0,total=0,step=Math.max(1,w/160);
            for(int x=0;x<w;x+=step) {
                int c=bm.getPixel(x,y);
                if(Color.red(c)<28&&Color.green(c)<28&&Color.blue(c)<28) dark++;
                total++;
            }
            return total>0&&dark/(float)total>0.78f;
        };
        java.util.function.IntPredicate col=x->{
            int dark=0,total=0,step=Math.max(1,h/160);
            for(int y=0;y<h;y+=step) {
                int c=bm.getPixel(x,y);
                if(Color.red(c)<28&&Color.green(c)<28&&Color.blue(c)<28) dark++;
                total++;
            }
            return total>0&&dark/(float)total>0.78f;
        };
        int left=0,right=w,top=0,bottom=h;
        while(top<bottom-1&&row.test(top)) top++;
        while(bottom>top+1&&row.test(bottom-1)) bottom--;
        while(left<right-1&&col.test(left)) left++;
        while(right>left+1&&col.test(right-1)) right--;
        if(right-left<w/5||bottom-top<h/5) return new int[]{0,0,w,h};
        return new int[]{left,top,right,bottom};
    }

    private boolean save(Bitmap bitmap) throws Exception {
        String name="AutoCapture_"+new SimpleDateFormat("yyyyMMdd_HHmmss_SSS",Locale.US)
            .format(new Date())+".jpg";
        ContentValues values=new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME,name);
        values.put(MediaStore.Images.Media.MIME_TYPE,"image/jpeg");
        values.put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/AutoCapture");
        values.put(MediaStore.Images.Media.IS_PENDING,1);
        android.net.Uri uri=getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values);
        if(uri==null) return false;
        boolean complete=false;
        try {
            OutputStream out=getContentResolver().openOutputStream(uri);
            if(out==null) throw new IllegalStateException("No se pudo abrir el destino de la imagen");
            try {
                complete=bitmap.compress(Bitmap.CompressFormat.JPEG,94,out);
                out.flush();
            } finally { out.close(); }
            if(!complete) throw new IllegalStateException("La compresión JPEG devolvió false");
            ContentValues ready=new ContentValues();
            ready.put(MediaStore.Images.Media.IS_PENDING,0);
            if(getContentResolver().update(uri,ready,null,null)!=1)
                throw new IllegalStateException("No se pudo publicar la imagen guardada");
            return true;
        } catch(Exception e) {
            getContentResolver().delete(uri,null,null);
            throw e;
        }
    }

    @Override public void onDestroy() {
        running=false;
        handler.removeCallbacksAndMessages(null);
        try { if(stopView!=null&&wm!=null) wm.removeView(stopView); }
        catch(Exception e) { Log.w(TAG,"No se pudo retirar el botón flotante",e); }
        stopView=null;
        if(display!=null) display.release();
        if(reader!=null) reader.close();
        if(projection!=null) projection.stop();
        super.onDestroy();
    }
}
