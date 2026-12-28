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
    public static final String ACTION_START="com.pavo.autocapture.START",ACTION_STOP="com.pavo.autocapture.STOP";
    public static final String EXTRA_RESULT_CODE="resultCode",EXTRA_DATA="projectionData";
    private static final String CHANNEL="autocapture_capture",TAG="AutoCapture";
    private static final int MAX_CAPTURE_ATTEMPTS=5;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private MediaProjection projection; private ImageReader reader; private VirtualDisplay display;
    private View tapMarker; private WindowManager windowManager;
    private boolean running,busy; private int width,height,density,successfulCaptures; private long intervalMs=5000L;
    @Override public IBinder onBind(Intent intent){return null;}
    @Override public int onStartCommand(Intent intent,int flags,int startId) {
        if(intent!=null&&ACTION_STOP.equals(intent.getAction())) { stopSelf(); return START_NOT_STICKY; }
        if(intent!=null&&ACTION_START.equals(intent.getAction())&&!running) begin(intent);
        return START_NOT_STICKY;
    }
    private void begin(Intent intent) {
        NotificationManager nm=getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL,"AutoCapture captura",NotificationManager.IMPORTANCE_LOW));
        PendingIntent stop=PendingIntent.getService(this,10,new Intent(this,CaptureService.class).setAction(ACTION_STOP),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        Notification n=new Notification.Builder(this,CHANNEL).setContentTitle("AutoCapture está activo").setContentText("Preparando captura")
            .setSmallIcon(android.R.drawable.ic_menu_camera).addAction(new Notification.Action.Builder(null,"DETENER",stop).build()).build();
        startForeground(10,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        intervalMs=getSharedPreferences("settings",MODE_PRIVATE).getLong("interval",5L)*1000L;
        DisplayMetrics metrics=new DisplayMetrics(); ((WindowManager)getSystemService(WINDOW_SERVICE)).getDefaultDisplay().getRealMetrics(metrics);
        width=metrics.widthPixels; height=metrics.heightPixels; density=metrics.densityDpi;
        Intent data=intent.getParcelableExtra(EXTRA_DATA);
        if(data==null){Log.e(TAG,"Falta el permiso/dato de MediaProjection");stopSelf();return;}
        try {
            MediaProjectionManager manager=(MediaProjectionManager)getSystemService(MEDIA_PROJECTION_SERVICE);
            projection=manager.getMediaProjection(intent.getIntExtra(EXTRA_RESULT_CODE,Activity.RESULT_CANCELED),data);
            if(projection==null)throw new IllegalStateException("MediaProjection no disponible");
            projection.registerCallback(new MediaProjection.Callback(){@Override public void onStop(){stopSelf();}},handler);
            reader=ImageReader.newInstance(width,height,PixelFormat.RGBA_8888,3);
            display=projection.createVirtualDisplay("AutoCapture",width,height,density,DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,reader.getSurface(),null,handler);
            if(display==null)throw new IllegalStateException("No se pudo crear VirtualDisplay");
            running=true; sendControl(FloatingControlService.ACTION_RUNNING); handler.postDelayed(this::startCycle,900L);
        } catch(Exception e){Log.e(TAG,"No se pudo iniciar la captura de pantalla",e);stopSelf();}
    }
    private void sendControl(String action) {
        if(!getSharedPreferences("settings",MODE_PRIVATE).getBoolean("floating_control_enabled",false)) return;
        try{startService(new Intent(this,FloatingControlService.class).setAction(action));}
        catch(Exception e){Log.w(TAG,"No se pudo actualizar el control flotante",e);}
    }
    private void startCycle() {
        if(!running||busy)return; busy=true; sendControl(FloatingControlService.ACTION_HIDE);
        handler.postDelayed(()->captureAttempt(0),350L);
    }
    private void captureAttempt(int attempt) {
        if(!running){finishCycle(false);return;}
        Image image=null; Bitmap padded=null,frame=null,crop=null;
        try {
            image=reader.acquireLatestImage();
            if(image==null){retryCapture(attempt,"MediaProjection todavía no entregó un frame");return;}
            Image.Plane plane=image.getPlanes()[0]; int pixelStride=plane.getPixelStride(),rowStride=plane.getRowStride();
            int paddedWidth=rowStride/pixelStride;
            padded=Bitmap.createBitmap(paddedWidth,height,Bitmap.Config.ARGB_8888); padded.copyPixelsFromBuffer(plane.getBuffer());
            frame=Bitmap.createBitmap(padded,0,0,width,height);
            int[] bounds=findBounds(frame);
            crop=Bitmap.createBitmap(frame,bounds[0],bounds[1],bounds[2]-bounds[0],bounds[3]-bounds[1]);
            Log.i(TAG,"Recorte detectado: x="+bounds[0]+" y="+bounds[1]+" ancho="+(bounds[2]-bounds[0])+" alto="+(bounds[3]-bounds[1])+" sobre "+width+"x"+height);
        } catch(Exception e){Log.e(TAG,"Falló la captura o el recorte (intento "+(attempt+1)+")",e);}
        finally {
            if(image!=null)image.close();
            if(padded!=null&&!padded.isRecycled())padded.recycle();
            if(frame!=null&&!frame.isRecycled())frame.recycle();
        }
        if(crop==null){retryCapture(attempt,"No se obtuvo una imagen recortada");return;}
        boolean saved=false;
        try{saved=save(crop);}catch(Exception e){Log.e(TAG,"No se pudo guardar la captura",e);}
        finally{if(!crop.isRecycled())crop.recycle();}
        if(!saved){retryCapture(attempt,"El guardado no se confirmó");return;}
        successfulCaptures++; updateNotification(); sendControl(FloatingControlService.ACTION_SHOW_CONTROL); finishCycle(true);
    }
    private void retryCapture(int attempt,String reason) {
        Log.w(TAG,reason);
        if(!running){finishCycle(false);return;}
        if(attempt+1<MAX_CAPTURE_ATTEMPTS)handler.postDelayed(()->captureAttempt(attempt+1),250L);
        else{Log.e(TAG,"Se agotaron los intentos; se omite el toque porque la captura no se guardó");finishCycle(false);}
    }
    private void finishCycle(boolean captureSucceeded) {
        if(!running){busy=false;removeTapMarker();return;}
        if(!captureSucceeded){sendControl(FloatingControlService.ACTION_SHOW_CONTROL);busy=false;handler.postDelayed(this::startCycle,intervalMs);return;}
        float nx=getSharedPreferences("settings",MODE_PRIVATE).getFloat("tap_x",0.75f);
        float ny=getSharedPreferences("settings",MODE_PRIVATE).getFloat("tap_y",0.5f);
        float x=Math.min(width-1f,Math.max(0f,Math.min(1f,nx))*width);
        float y=Math.min(height-1f,Math.max(0f,Math.min(1f,ny))*height);
        showTapMarker(x,y);
        TapAccessibilityService tap=TapAccessibilityService.instance;
        if(tap==null){Log.e(TAG,"Accesibilidad no está conectada; no se ejecutó el toque");removeTapMarker();busy=false;handler.postDelayed(this::startCycle,intervalMs);return;}
        handler.postDelayed(()->tap.tap(x,y,()->{
            removeTapMarker(); if(!running){busy=false;return;} busy=false; handler.postDelayed(this::startCycle,intervalMs);
        }),120L);
    }
    private void showTapMarker(float x,float y) {
        removeTapMarker();
        try {
            windowManager=(WindowManager)getSystemService(WINDOW_SERVICE);
            View marker=new View(this){
                private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
                @Override protected void onDraw(Canvas canvas){
                    super.onDraw(canvas);float cx=getWidth()/2f,cy=getHeight()/2f;
                    paint.setColor(Color.WHITE);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(5f);canvas.drawCircle(cx,cy,19f,paint);
                    paint.setColor(Color.RED);paint.setStrokeWidth(3f);canvas.drawCircle(cx,cy,13f,paint);
                    canvas.drawLine(cx-25f,cy,cx+25f,cy,paint);canvas.drawLine(cx,cy-25f,cx,cy+25f,paint);
                }
            };
            WindowManager.LayoutParams p=new WindowManager.LayoutParams(56,56,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE|WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,PixelFormat.TRANSLUCENT);
            p.gravity=Gravity.TOP|Gravity.LEFT;p.x=Math.round(x-28f);p.y=Math.round(y-28f);windowManager.addView(marker,p);tapMarker=marker;
        }catch(Exception e){Log.e(TAG,"No se pudo mostrar la marca del punto de pulsación",e);}
    }
    private void removeTapMarker(){
        if(tapMarker==null||windowManager==null)return;
        try{windowManager.removeView(tapMarker);}catch(Exception e){Log.w(TAG,"No se pudo quitar la marca de pulsación",e);}
        tapMarker=null;
    }
    private int[] findBounds(Bitmap bm) {
        int w=bm.getWidth(),h=bm.getHeight(),top=0,bottom=h,left=0,right=w;
        while(top<bottom-1&&isDarkLine(bm,true,top))top++;
        while(bottom>top+1&&isDarkLine(bm,true,bottom-1))bottom--;
        while(left<right-1&&isDarkLine(bm,false,left))left++;
        while(right>left+1&&isDarkLine(bm,false,right-1))right--;
        if(right-left<w/4||bottom-top<h/4)return new int[]{0,0,w,h};
        return new int[]{left,top,right,bottom};
    }
    private boolean isDarkLine(Bitmap bm,boolean horizontal,int position) {
        int length=horizontal?bm.getWidth():bm.getHeight(),samples=Math.min(240,length),dark=0;
        for(int i=0;i<samples;i++){
            int coordinate=samples==1?0:(int)((long)i*(length-1)/(samples-1));
            int c=horizontal?bm.getPixel(coordinate,position):bm.getPixel(position,coordinate);
            if(Color.red(c)<=42&&Color.green(c)<=42&&Color.blue(c)<=42)dark++;
        }
        return samples>0&&dark/(float)samples>=0.92f;
    }
    private boolean save(Bitmap bitmap)throws Exception {
        String name="AutoCapture_"+new SimpleDateFormat("yyyyMMdd_HHmmss_SSS",Locale.US).format(new Date())+".jpg";
        ContentValues values=new ContentValues();values.put(MediaStore.Images.Media.DISPLAY_NAME,name);values.put(MediaStore.Images.Media.MIME_TYPE,"image/jpeg");
        values.put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/AutoCapture");values.put(MediaStore.Images.Media.IS_PENDING,1);
        android.net.Uri uri=getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values);if(uri==null)return false;
        try{
            OutputStream out=getContentResolver().openOutputStream(uri);if(out==null)throw new IllegalStateException("No se pudo abrir el destino de la imagen");
            boolean compressed;try{compressed=bitmap.compress(Bitmap.CompressFormat.JPEG,94,out);out.flush();}finally{out.close();}
            if(!compressed)throw new IllegalStateException("La compresión JPEG devolvió false");
            ContentValues ready=new ContentValues();ready.put(MediaStore.Images.Media.IS_PENDING,0);
            if(getContentResolver().update(uri,ready,null,null)!=1)throw new IllegalStateException("No se pudo publicar la imagen guardada");
            return true;
        }catch(Exception e){getContentResolver().delete(uri,null,null);throw e;}
    }
    private void updateNotification(){
        Notification n=new Notification.Builder(this,CHANNEL).setContentTitle("AutoCapture está activo").setContentText("Capturas guardadas: "+successfulCaptures)
            .setSmallIcon(android.R.drawable.ic_menu_camera).build();getSystemService(NotificationManager.class).notify(10,n);
    }
    @Override public void onDestroy(){
        running=false;busy=false;handler.removeCallbacksAndMessages(null);removeTapMarker();sendControl(FloatingControlService.ACTION_IDLE);
        if(display!=null)display.release();if(reader!=null)reader.close();if(projection!=null)projection.stop();super.onDestroy();
    }
}