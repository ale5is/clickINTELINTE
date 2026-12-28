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
import android.view.*;
import android.widget.Button;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.*;

public class CaptureService extends Service {
    public static final String ACTION_START="com.pavo.autocapture.START", ACTION_STOP="com.pavo.autocapture.STOP";
    public static final String EXTRA_RESULT_CODE="resultCode", EXTRA_DATA="projectionData";
    private static final String CHANNEL="autocapture";
    private final Handler handler=new Handler(Looper.getMainLooper());
    private MediaProjection projection; private ImageReader reader; private VirtualDisplay display;
    private View stopView; private WindowManager wm; private boolean running,busy;
    private int width,height,density; private long intervalMs=5000;
    @Override public IBinder onBind(Intent i) { return null; }
    @Override public int onStartCommand(Intent i,int flags,int id) {
        if(i!=null && ACTION_STOP.equals(i.getAction())) { stopSelf(); return START_NOT_STICKY; }
        if(i!=null && ACTION_START.equals(i.getAction()) && !running) begin(i);
        return START_NOT_STICKY;
    }
    private void begin(Intent i) {
        NotificationManager nm=getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL,"AutoCapture",NotificationManager.IMPORTANCE_LOW));
        PendingIntent pi=PendingIntent.getService(this,1,new Intent(this,CaptureService.class).setAction(ACTION_STOP),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        Notification n=new Notification.Builder(this,CHANNEL).setContentTitle("AutoCapture activo")
            .setContentText("Capturando, recortando y tocando automáticamente").setSmallIcon(android.R.drawable.ic_menu_camera)
            .addAction(new Notification.Action.Builder(null,"DETENER",pi).build()).build();
        startForeground(10,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        intervalMs=getSharedPreferences("settings",MODE_PRIVATE).getLong("interval",5)*1000;
        width=getResources().getDisplayMetrics().widthPixels; height=getResources().getDisplayMetrics().heightPixels;
        density=getResources().getDisplayMetrics().densityDpi;
        Intent data=i.getParcelableExtra(EXTRA_DATA); if(data==null) { stopSelf(); return; }
        MediaProjectionManager m=(MediaProjectionManager)getSystemService(MEDIA_PROJECTION_SERVICE);
        projection=m.getMediaProjection(i.getIntExtra(EXTRA_RESULT_CODE,Activity.RESULT_CANCELED),data);
        reader=ImageReader.newInstance(width,height,PixelFormat.RGBA_8888,2);
        display=projection.createVirtualDisplay("AutoCapture",width,height,density,DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,reader.getSurface(),null,handler);
        projection.registerCallback(new MediaProjection.Callback() {
            @Override public void onStop() { stopSelf(); }
        }, handler);
        running=true; showStop(); handler.postDelayed(this::cycle,800);
    }
    private void showStop() {
        if(!Settings.canDrawOverlays(this)||stopView!=null) return;
        wm=(WindowManager)getSystemService(WINDOW_SERVICE);
        Button b=new Button(this); b.setText("DETENER"); b.setTextColor(Color.WHITE); b.setBackgroundColor(0xFFD32F2F);
        b.setOnClickListener(v->stopSelf());
        WindowManager.LayoutParams p=new WindowManager.LayoutParams(-2,-2,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,PixelFormat.TRANSLUCENT);
        p.gravity=Gravity.TOP|Gravity.END; p.x=12; p.y=140; wm.addView(b,p); stopView=b;
    }
    private void cycle() {
        if(!running||busy) return; busy=true; if(stopView!=null) stopView.setVisibility(View.INVISIBLE);
        handler.postDelayed(()->{
            try {
                Image image=reader.acquireLatestImage();
                if(image!=null) {
                    Image.Plane plane=image.getPlanes()[0]; int ps=plane.getPixelStride(),rs=plane.getRowStride();
                    Bitmap full=Bitmap.createBitmap(rs/ps,height,Bitmap.Config.ARGB_8888);
                    full.copyPixelsFromBuffer(plane.getBuffer()); image.close();
                    Bitmap frame=Bitmap.createBitmap(full,0,0,width,height); full.recycle();
                    int[] bounds=findBounds(frame); Bitmap crop=Bitmap.createBitmap(frame,bounds[0],bounds[1],bounds[2]-bounds[0],bounds[3]-bounds[1]);
                    frame.recycle(); save(crop); crop.recycle();
                }
            } catch(Exception ignored) {}
            if(stopView!=null) stopView.setVisibility(View.VISIBLE); busy=false;
            if(running) {
                Runnable next=()->handler.postDelayed(this::cycle,intervalMs);
                TapAccessibilityService t=TapAccessibilityService.instance;
                if(t!=null) t.tap(width*.75f,height*.5f,next); else handler.postDelayed(this::cycle,intervalMs);
            }
        },350);
    }
    private int[] findBounds(Bitmap bm) {
        int w=bm.getWidth(),h=bm.getHeight();
        java.util.function.IntPredicate row=y->{int d=0,n=0,s=Math.max(1,w/160);for(int x=0;x<w;x+=s){int c=bm.getPixel(x,y);if(Color.red(c)<28&&Color.green(c)<28&&Color.blue(c)<28)d++;n++;}return n>0&&d/(float)n>.78f;};
        java.util.function.IntPredicate col=x->{int d=0,n=0,s=Math.max(1,h/160);for(int y=0;y<h;y+=s){int c=bm.getPixel(x,y);if(Color.red(c)<28&&Color.green(c)<28&&Color.blue(c)<28)d++;n++;}return n>0&&d/(float)n>.78f;};
        int l=0,r=w,t=0,b=h; while(t<b-1&&row.test(t))t++; while(b>t+1&&row.test(b-1))b--;
        while(l<r-1&&col.test(l))l++; while(r>l+1&&col.test(r-1))r--;
        if(r-l<w/5||b-t<h/5)return new int[]{0,0,w,h}; return new int[]{l,t,r,b};
    }
    private boolean save(Bitmap bm)throws Exception {
        String name="AutoCapture_"+new SimpleDateFormat("yyyyMMdd_HHmmss_SSS",Locale.US).format(new Date())+".jpg";
        ContentValues v=new ContentValues();v.put(MediaStore.Images.Media.DISPLAY_NAME,name);v.put(MediaStore.Images.Media.MIME_TYPE,"image/jpeg");
        v.put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/AutoCapture");
        android.net.Uri u=getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,v);
        if(u!=null){OutputStream o=getContentResolver().openOutputStream(u);if(o!=null){try{bm.compress(Bitmap.CompressFormat.JPEG,94,o);}finally{o.close();}}}
    }
    @Override public void onDestroy() {
        running=false;handler.removeCallbacksAndMessages(null);
        try{if(stopView!=null&&wm!=null)wm.removeView(stopView);}catch(Exception ignored){}
        stopView=null;if(display!=null)display.release();if(reader!=null)reader.close();if(projection!=null)projection.stop();super.onDestroy();
    }
}
