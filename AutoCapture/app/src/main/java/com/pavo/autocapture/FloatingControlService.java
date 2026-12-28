package com.pavo.autocapture;

import android.app.*;
import android.content.*;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.os.IBinder;
import android.provider.Settings;
import android.util.Log;
import android.view.*;
import android.widget.Button;

public class FloatingControlService extends Service {
    public static final String ACTION_SHOW="com.pavo.autocapture.FLOAT_SHOW";
    public static final String ACTION_RUNNING="com.pavo.autocapture.FLOAT_RUNNING";
    public static final String ACTION_READY="com.pavo.autocapture.FLOAT_READY";
    public static final String ACTION_IDLE="com.pavo.autocapture.FLOAT_IDLE";
    public static final String ACTION_HIDE="com.pavo.autocapture.FLOAT_HIDE";
    public static final String ACTION_SHOW_CONTROL="com.pavo.autocapture.FLOAT_SHOW_CONTROL";
    public static final String ACTION_EXIT="com.pavo.autocapture.FLOAT_EXIT";
    private static final String CHANNEL="autocapture_control",TAG="AutoCapture";
    private WindowManager wm;
    private Button control;
    private boolean running;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent intent,int flags,int startId) {
        String action=intent==null?ACTION_SHOW:intent.getAction();
        if (ACTION_EXIT.equals(action)) {
            getSharedPreferences("settings",MODE_PRIVATE).edit().putBoolean("floating_control_enabled",false).apply();
            startService(new Intent(this,CaptureService.class).setAction(CaptureService.ACTION_SHUTDOWN));
            stopService(new Intent(this,CaptureRegionOverlayService.class));
            stopSelf(); return START_NOT_STICKY;
        }
        if (ACTION_SHOW.equals(action)) getSharedPreferences("settings",MODE_PRIVATE).edit().putBoolean("floating_control_enabled",true).apply();
        ensureForeground();
        if (ACTION_RUNNING.equals(action)) running=true;
        if (ACTION_READY.equals(action)||ACTION_IDLE.equals(action)) running=false;
        if ((ACTION_RUNNING.equals(action)||ACTION_READY.equals(action)||ACTION_IDLE.equals(action)) && control!=null)
            control.setVisibility(View.VISIBLE);
        if (ACTION_HIDE.equals(action)) {
            if (control!=null) control.setVisibility(View.INVISIBLE);
            updateNotification(); return START_STICKY;
        }
        if (ACTION_SHOW_CONTROL.equals(action)&&control!=null) control.setVisibility(View.VISIBLE);
        if (Settings.canDrawOverlays(this)) showControl();
        updateControlText(); updateNotification();
        return START_STICKY;
    }

    private void ensureForeground() {
        NotificationManager nm=getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL,"Control AutoCapture",NotificationManager.IMPORTANCE_LOW));
        PendingIntent exit=PendingIntent.getService(this,21,new Intent(this,FloatingControlService.class).setAction(ACTION_EXIT),
            PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        Notification n=new Notification.Builder(this,CHANNEL).setContentTitle("AutoCapture · control flotante")
            .setContentText(running?"Captura activa":"Listo para iniciar").setSmallIcon(android.R.drawable.ic_menu_camera)
            .addAction(new Notification.Action.Builder(null,"CERRAR CONTROL",exit).build()).build();
        startForeground(11,n);
    }

    private void updateNotification() {
        Notification n=new Notification.Builder(this,CHANNEL).setContentTitle("AutoCapture · control flotante")
            .setContentText(running?"Captura activa":"Listo para iniciar").setSmallIcon(android.R.drawable.ic_menu_camera).build();
        getSystemService(NotificationManager.class).notify(11,n);
    }

    private void showControl() {
        if (control!=null||!Settings.canDrawOverlays(this)) return;
        try {
            wm=(WindowManager)getSystemService(WINDOW_SERVICE);
            control=new Button(this); control.setTextColor(Color.WHITE); control.setBackgroundColor(0xFF1565C0);
            control.setAllCaps(false); control.setOnClickListener(v->toggle());
            WindowManager.LayoutParams p=new WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
            p.gravity=Gravity.TOP|Gravity.END; p.x=12; p.y=150; wm.addView(control,p); updateControlText();
        } catch(Exception e) { Log.e(TAG,"No se pudo mostrar el control flotante",e); control=null; }
    }

    private void updateControlText() { if(control!=null) control.setText(running?"DETENER":"INICIAR"); }

    private void toggle() {
        String action=running?CaptureService.ACTION_STOP:CaptureService.ACTION_RESUME;
        try { startService(new Intent(this,CaptureService.class).setAction(action)); }
        catch(Exception e) { Log.e(TAG,"No se pudo cambiar el estado de captura",e); }
    }

    @Override public void onDestroy() {
        if (control!=null&&wm!=null) {
            try { wm.removeView(control); } catch(Exception e) { Log.w(TAG,"No se pudo quitar el control flotante",e); }
        }
        control=null; super.onDestroy();
    }
}
