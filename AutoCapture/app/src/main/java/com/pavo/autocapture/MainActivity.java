package com.pavo.autocapture;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.*;

public class MainActivity extends Activity {
    private static final int REQUEST_CAPTURE = 4102;
    private EditText interval;
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this); root.setOrientation(1);
        root.setGravity(Gravity.CENTER_HORIZONTAL); root.setPadding(36,48,36,36);
        TextView title = new TextView(this); title.setText("AutoCapture"); title.setTextSize(28); root.addView(title);
        TextView info = new TextView(this); info.setText("Capturar → recortar borde → guardar → tocar centro-derecha → esperar → repetir");
        info.setTextSize(16); info.setPadding(0,24,0,24); root.addView(info);
        interval = new EditText(this); interval.setHint("Segundos entre ciclos (ej. 5)");
        interval.setText("5"); interval.setInputType(2); root.addView(interval);
        Button overlay = new Button(this); overlay.setText("1. Permitir botón flotante");
        overlay.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:"+getPackageName())))); root.addView(overlay);
        Button access = new Button(this); access.setText("2. Activar toques automáticos");
        access.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))); root.addView(access);
        Button start = new Button(this); start.setText("INICIAR");
        start.setOnClickListener(v -> {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this,"Primero permití mostrar sobre otras aplicaciones.",Toast.LENGTH_LONG).show();
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:"+getPackageName())));
                return;
            }
            if (!isTapServiceEnabled()) {
                Toast.makeText(this,"Primero activá el servicio de Accesibilidad de AutoCapture.",Toast.LENGTH_LONG).show();
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                return;
            }
            long seconds; try { seconds=Long.parseLong(interval.getText().toString()); } catch(Exception e) { seconds=5; }
            getSharedPreferences("settings",MODE_PRIVATE).edit().putLong("interval",Math.max(1,Math.min(3600,seconds))).apply();
            MediaProjectionManager m=(MediaProjectionManager)getSystemService(MEDIA_PROJECTION_SERVICE);
            startActivityForResult(m.createScreenCaptureIntent(),REQUEST_CAPTURE);
        }); root.addView(start);
        Button stop = new Button(this); stop.setText("DETENER");
        stop.setOnClickListener(v -> stopService(new Intent(this,CaptureService.class))); root.addView(stop);
        setContentView(root);
    }
    private boolean isTapServiceEnabled() {
        String enabled = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (TextUtils.isEmpty(enabled)) return false;
        ComponentName expected = new ComponentName(this, TapAccessibilityService.class);
        TextUtils.SimpleStringSplitter splitter = new TextUtils.SimpleStringSplitter(':');
        splitter.setString(enabled);
        for (String item : splitter) {
            ComponentName actual = ComponentName.unflattenFromString(item);
            if (expected.equals(actual)) return true;
        }
        return false;
    }
    @Override protected void onActivityResult(int requestCode,int resultCode,Intent data) {
        super.onActivityResult(requestCode,resultCode,data);
        if(requestCode==REQUEST_CAPTURE && resultCode==RESULT_OK && data!=null) {
            Intent s=new Intent(this,CaptureService.class).setAction(CaptureService.ACTION_START);
            s.putExtra(CaptureService.EXTRA_RESULT_CODE,resultCode); s.putExtra(CaptureService.EXTRA_DATA,data);
            startForegroundService(s);
        }
    }
}
