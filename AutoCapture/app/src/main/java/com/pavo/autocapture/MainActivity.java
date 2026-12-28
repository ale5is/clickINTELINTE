package com.pavo.autocapture;
import android.app.Activity;
import android.content.ComponentName;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;
import android.os.Build;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.*;
public class MainActivity extends Activity {
    public static final String ACTION_REQUEST_CAPTURE="com.pavo.autocapture.REQUEST_CAPTURE";
    public static final String ACTION_POINT_SAVED="com.pavo.autocapture.POINT_SAVED";
    private final BroadcastReceiver pointSavedReceiver=new BroadcastReceiver(){
        @Override public void onReceive(Context context,Intent intent){updateStatus();}
    };
    private static final int REQUEST_CAPTURE=4102;
    private EditText interval;
    private TextView permissionStatus,pointStatus;
    private boolean requestFromFloating;
    private boolean handlingFloatingRequest;
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        requestFromFloating=ACTION_REQUEST_CAPTURE.equals(getIntent().getAction());
        buildUi();
    }
    private void buildUi() {
        LinearLayout root=new LinearLayout(this); root.setOrientation(1); root.setGravity(Gravity.CENTER_HORIZONTAL); root.setPadding(36,32,36,28);
        TextView title=new TextView(this); title.setText("AutoCapture"); title.setTextSize(28); root.addView(title);
        TextView info=new TextView(this); info.setText("Capturar → recortar bordes → guardar → mostrar y pulsar la zona elegida → repetir."); info.setTextSize(16); info.setPadding(0,18,0,18); root.addView(info);
        permissionStatus=new TextView(this); permissionStatus.setTextSize(14); root.addView(permissionStatus);
        Button overlay=new Button(this); overlay.setText("1. Permitir botón flotante"); overlay.setOnClickListener(v->openOverlaySettings()); root.addView(overlay);
        Button access=new Button(this); access.setText("2. Activar permiso de Accesibilidad"); access.setOnClickListener(v->startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))); root.addView(access);
        interval=new EditText(this); interval.setHint("Segundos entre ciclos"); interval.setText(String.valueOf(getSharedPreferences("settings",MODE_PRIVATE).getLong("interval",5))); interval.setInputType(2); root.addView(interval);
        pointStatus=new TextView(this); pointStatus.setTextSize(15); pointStatus.setPadding(0,12,0,4); root.addView(pointStatus);
        Button choose=new Button(this); choose.setText("CONFIGURAR ZONA DE PULSACIÓN"); choose.setOnClickListener(v->configureTapPoint()); root.addView(choose);
        Button start=new Button(this); start.setText("INICIAR"); start.setOnClickListener(v->startWithPermissions()); root.addView(start);
        Button stop=new Button(this); stop.setText("DETENER"); stop.setOnClickListener(v->startService(new Intent(this,CaptureService.class).setAction(CaptureService.ACTION_STOP))); root.addView(stop);
        setContentView(root); updateStatus();
    }
    @Override protected void onStart() {
        super.onStart();
        IntentFilter filter=new IntentFilter(ACTION_POINT_SAVED);
        if(Build.VERSION.SDK_INT>=33) registerReceiver(pointSavedReceiver,filter,Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(pointSavedReceiver,filter);
    }
    @Override protected void onStop() {
        try{unregisterReceiver(pointSavedReceiver);}catch(IllegalArgumentException ignored){}
        super.onStop();
    }
    @Override protected void onResume() {
        super.onResume(); updateStatus();
        if(Settings.canDrawOverlays(this)) {
            try { startForegroundService(new Intent(this,FloatingControlService.class).setAction(FloatingControlService.ACTION_SHOW)); }
            catch(Exception e) { Toast.makeText(this,"No se pudo iniciar el control flotante: "+e.getMessage(),Toast.LENGTH_LONG).show(); }
        }
        processFloatingRequest();
    }
    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent); setIntent(intent);
        if(ACTION_REQUEST_CAPTURE.equals(intent.getAction())) { requestFromFloating=true; processFloatingRequest(); }
    }
    private void processFloatingRequest() {
        if(!requestFromFloating || handlingFloatingRequest) return;
        requestFromFloating=false; handlingFloatingRequest=true;
        getWindow().getDecorView().post(() -> { handlingFloatingRequest=false; startWithPermissions(); });
    }
    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if(hasFocus) updateStatus();
    }
    private void updateStatus() {
        if(permissionStatus==null) return;
        String overlay=Settings.canDrawOverlays(this)?"✓ Botón flotante permitido":"Falta permiso para mostrar sobre otras aplicaciones";
        String access=isTapServiceEnabled()?"✓ Accesibilidad activada":"Falta activar AutoCapture en Accesibilidad";
        permissionStatus.setText("Permisos necesarios:\n"+overlay+"\n"+access+"\nLa captura se autoriza con el diálogo de Android al iniciar.");
        if(pointStatus!=null) {
            float x=getSharedPreferences("settings",MODE_PRIVATE).getFloat("tap_x",0.75f);
            float y=getSharedPreferences("settings",MODE_PRIVATE).getFloat("tap_y",0.5f);
            pointStatus.setText(String.format(java.util.Locale.US,"Zona guardada: %.1f%% horizontal · %.1f%% vertical",x*100f,y*100f));
        }
    }
    private void openOverlaySettings() {
        startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,Uri.parse("package:"+getPackageName())));
    }
    private void startWithPermissions() {
        if(!Settings.canDrawOverlays(this)) {
            Toast.makeText(this,"Concedé el permiso para mostrar el botón flotante y volvé a INICIAR.",Toast.LENGTH_LONG).show(); openOverlaySettings(); return;
        }
        if(!isTapServiceEnabled()) {
            Toast.makeText(this,"Activá AutoCapture en Accesibilidad y volvé a INICIAR.",Toast.LENGTH_LONG).show();
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); return;
        }
        long seconds; try { seconds=Long.parseLong(interval.getText().toString().trim()); } catch(Exception e) { seconds=5; }
        getSharedPreferences("settings",MODE_PRIVATE).edit().putLong("interval",Math.max(1,Math.min(3600,seconds))).apply();
        MediaProjectionManager manager=(MediaProjectionManager)getSystemService(MEDIA_PROJECTION_SERVICE);
        startActivityForResult(manager.createScreenCaptureIntent(),REQUEST_CAPTURE);
    }
    private void configureTapPoint() {
        if(!Settings.canDrawOverlays(this)) {
            Toast.makeText(this,"Primero permití mostrar sobre otras aplicaciones.",Toast.LENGTH_LONG).show(); openOverlaySettings(); return;
        }
        startService(new Intent(this,TapPointSelectionService.class));
        Toast.makeText(this,"Tocá en pantalla la zona que querés pulsar.",Toast.LENGTH_LONG).show();
    }
    private boolean isTapServiceEnabled() {
        String enabled=Settings.Secure.getString(getContentResolver(),Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if(TextUtils.isEmpty(enabled)) return false;
        ComponentName expected=new ComponentName(this,TapAccessibilityService.class);
        TextUtils.SimpleStringSplitter splitter=new TextUtils.SimpleStringSplitter(':'); splitter.setString(enabled);
        for(String item:splitter) { ComponentName actual=ComponentName.unflattenFromString(item); if(expected.equals(actual)) return true; }
        return false;
    }
    @Override protected void onActivityResult(int requestCode,int resultCode,Intent data) {
        super.onActivityResult(requestCode,resultCode,data);
        if(requestCode==REQUEST_CAPTURE&&resultCode==RESULT_OK&&data!=null) {
            Intent service=new Intent(this,CaptureService.class).setAction(CaptureService.ACTION_START);
            service.putExtra(CaptureService.EXTRA_RESULT_CODE,resultCode); service.putExtra(CaptureService.EXTRA_DATA,data);
            startForegroundService(service);
        } else if(requestCode==REQUEST_CAPTURE) Toast.makeText(this,"No se concedió el permiso de captura.",Toast.LENGTH_LONG).show();
    }
}