package com.pavo.autocapture;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.widget.*;

public class MainActivity extends Activity {
    public static final String ACTION_REQUEST_CAPTURE="com.pavo.autocapture.REQUEST_CAPTURE";
    public static final String ACTION_POINT_SAVED="com.pavo.autocapture.POINT_SAVED";
    private static final int REQUEST_CAPTURE=4102;
    private EditText interval;
    private TextView permissionStatus,pointStatus,logPreview;
    private Button touchIndicatorsButton;

    @Override protected void onCreate(Bundle state) { super.onCreate(state); buildUi(); }

    private void buildUi() {
        LinearLayout root=new LinearLayout(this); root.setOrientation(1); root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(36,32,36,28);
        TextView title=new TextView(this); title.setText("AutoCapture"); title.setTextSize(28); root.addView(title);
        TextView info=new TextView(this);
        info.setText("Prepará el permiso una vez. Después, INICIAR en el control flotante captura, recorta la zona, pulsa una vez y espera.");
        info.setTextSize(16); info.setPadding(0,18,0,18); root.addView(info);
        permissionStatus=new TextView(this); permissionStatus.setTextSize(14); root.addView(permissionStatus);
        Button overlay=new Button(this); overlay.setText("1. Permitir botón flotante");
        overlay.setOnClickListener(v->openOverlaySettings()); root.addView(overlay);
        Button access=new Button(this); access.setText("2. Activar permiso de Accesibilidad");
        access.setOnClickListener(v->startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))); root.addView(access);
        interval=new EditText(this); interval.setHint("Segundos entre ciclos");
        interval.setText(String.valueOf(getSharedPreferences("settings",MODE_PRIVATE).getLong("interval",5)));
        interval.setInputType(2); root.addView(interval);
        touchIndicatorsButton=new Button(this);
        touchIndicatorsButton.setOnClickListener(v -> toggleTouchIndicators());
        root.addView(touchIndicatorsButton);
        updateTouchIndicatorsButton();
        // Persist every valid edit, not only when the user prepares a new
        // MediaProjection session. This also updates an already-running service.
        interval.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s,int start,int count,int after) { }
            @Override public void onTextChanged(CharSequence s,int start,int before,int count) {
                String value=s.toString().trim();
                if(value.isEmpty()) return;
                try {
                    long seconds=Long.parseLong(value);
                    long safe=Math.max(1,Math.min(3600,seconds));
                    getSharedPreferences("settings",MODE_PRIVATE).edit().putLong("interval",safe).apply();
                    Intent update=new Intent(MainActivity.this,CaptureService.class).setAction(CaptureService.ACTION_INTERVAL_CHANGED);
                    startService(update);
                } catch(NumberFormatException ignored) { }
            }
            @Override public void afterTextChanged(Editable s) { }
        });
        pointStatus=new TextView(this); pointStatus.setTextSize(15); pointStatus.setPadding(0,12,0,4); root.addView(pointStatus);
        Button chooseTap=new Button(this); chooseTap.setText("CONFIGURAR PUNTO DE PULSACIÓN");
        chooseTap.setOnClickListener(v->configureTapPoint()); root.addView(chooseTap);
        Button prepare=new Button(this); prepare.setText("PREPARAR CAPTURA");
        prepare.setOnClickListener(v->startWithPermissions()); root.addView(prepare);
        TextView logTitle=new TextView(this); logTitle.setText("REGISTRO DE DIAGNÓSTICO");
        logTitle.setTextSize(18); logTitle.setPadding(0,22,0,6); root.addView(logTitle);
        Button copyLog=new Button(this); copyLog.setText("COPIAR LOG COMPLETO");
        copyLog.setOnClickListener(v->copyDiagnosticLog()); root.addView(copyLog);
        logPreview=new TextView(this); logPreview.setTextSize(11); logPreview.setTextIsSelectable(true);
        logPreview.setPadding(10,10,10,10); logPreview.setBackgroundColor(0xFFEFEFEF);
        root.addView(logPreview);
        ScrollView scroll=new ScrollView(this); scroll.setFillViewport(true); scroll.addView(root);
        setContentView(scroll); updateStatus(); refreshDiagnosticLog();
    }

    @Override protected void onResume() {
        super.onResume(); updateStatus(); refreshDiagnosticLog();
        if (Settings.canDrawOverlays(this)) {
            try { startForegroundService(new Intent(this,FloatingControlService.class).setAction(FloatingControlService.ACTION_SHOW)); }
            catch(Exception e) { Toast.makeText(this,"No se pudo iniciar el control flotante: "+e.getMessage(),Toast.LENGTH_LONG).show(); }
        }
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus); if(hasFocus) updateStatus();
    }

    private void toggleTouchIndicators() {
        boolean currentlyVisible=getSharedPreferences("settings",MODE_PRIVATE).getBoolean("touch_indicators_visible",true);
        CaptureService.setTouchIndicatorsVisible(this,!currentlyVisible);
        updateTouchIndicatorsButton();
        Toast.makeText(this,!currentlyVisible?"Indicadores de toque visibles":"Indicadores de toque ocultos; las pulsaciones siguen activas",Toast.LENGTH_SHORT).show();
    }

    private void updateTouchIndicatorsButton() {
        if(touchIndicatorsButton==null) return;
        boolean visible=getSharedPreferences("settings",MODE_PRIVATE).getBoolean("touch_indicators_visible",true);
        touchIndicatorsButton.setText(visible?"OCULTAR TOQUES VISIBLES":"MOSTRAR TOQUES VISIBLES");
    }

    private void updateStatus() {
        if(permissionStatus==null) return;
        String overlay=Settings.canDrawOverlays(this)?"✓ Botón flotante permitido":"Falta permiso para mostrar sobre otras aplicaciones";
        String access=isTapServiceEnabled()?"✓ Accesibilidad activada":"Falta activar AutoCapture en Accesibilidad";
        permissionStatus.setText("Permisos necesarios:\n"+overlay+"\n"+access+
            "\nLa autorización de captura se solicita al preparar la sesión.");
        if(pointStatus!=null) {
            float x=getSharedPreferences("settings",MODE_PRIVATE).getFloat("tap_x",0.75f);
            float y=getSharedPreferences("settings",MODE_PRIVATE).getFloat("tap_y",0.5f);
            pointStatus.setText(String.format(java.util.Locale.US,"Punto de pulsación: %.1f%% horizontal · %.1f%% vertical",x*100f,y*100f));
        }
    }

    private void refreshDiagnosticLog() {
        if(logPreview==null) return;
        String tail=DiagnosticLog.getTail(this,14);
        logPreview.setText(tail.isEmpty()?"Todavía no hay eventos registrados.":tail);
    }

    private void copyDiagnosticLog() {
        String contents=DiagnosticLog.getLog(this);
        if(contents.trim().isEmpty()) contents="AutoCapture: todavía no hay eventos registrados.";
        ClipboardManager clipboard=(ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
        clipboard.setPrimaryClip(ClipData.newPlainText("AutoCapture diagnostic log",contents));
        Toast.makeText(this,"Log completo copiado al portapapeles ("+contents.length()+" caracteres).",Toast.LENGTH_LONG).show();
        refreshDiagnosticLog();
    }

    private void openOverlaySettings() {
        startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,Uri.parse("package:"+getPackageName())));
    }

    private void startWithPermissions() {
        if(!Settings.canDrawOverlays(this)) {
            Toast.makeText(this,"Concedé el permiso para mostrar sobre otras aplicaciones.",Toast.LENGTH_LONG).show();
            openOverlaySettings(); return;
        }
        if(!isTapServiceEnabled()) {
            Toast.makeText(this,"Activá AutoCapture en Accesibilidad y volvé a preparar la captura.",Toast.LENGTH_LONG).show();
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); return;
        }
        long seconds;
        try { seconds=Long.parseLong(interval.getText().toString().trim()); } catch(Exception e) { seconds=5; }
        seconds=Math.max(1,Math.min(3600,seconds));
        getSharedPreferences("settings",MODE_PRIVATE).edit().putLong("interval",seconds).apply();
        MediaProjectionManager manager=(MediaProjectionManager)getSystemService(MEDIA_PROJECTION_SERVICE);
        startActivityForResult(manager.createScreenCaptureIntent(),REQUEST_CAPTURE);
    }

    private void configureTapPoint() {
        if(!Settings.canDrawOverlays(this)) {
            Toast.makeText(this,"Primero permití mostrar sobre otras aplicaciones.",Toast.LENGTH_LONG).show();
            openOverlaySettings(); return;
        }
        startService(new Intent(this,TapPointSelectionService.class));
        Toast.makeText(this,"Tocá en pantalla la zona que querés pulsar.",Toast.LENGTH_LONG).show();
    }

    private boolean isTapServiceEnabled() {
        String enabled=Settings.Secure.getString(getContentResolver(),Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if(TextUtils.isEmpty(enabled)) return false;
        ComponentName expected=new ComponentName(this,TapAccessibilityService.class);
        TextUtils.SimpleStringSplitter splitter=new TextUtils.SimpleStringSplitter(':'); splitter.setString(enabled);
        for(String item:splitter) {
            ComponentName actual=ComponentName.unflattenFromString(item);
            if(expected.equals(actual)) return true;
        }
        return false;
    }

    @Override protected void onActivityResult(int requestCode,int resultCode,Intent data) {
        super.onActivityResult(requestCode,resultCode,data);
        if(requestCode==REQUEST_CAPTURE&&resultCode==RESULT_OK&&data!=null) {
            Intent service=new Intent(this,CaptureService.class).setAction(CaptureService.ACTION_PREPARE);
            service.putExtra(CaptureService.EXTRA_RESULT_CODE,resultCode);
            service.putExtra(CaptureService.EXTRA_DATA,data);
            startForegroundService(service);
            Toast.makeText(this,"Captura preparada. Volvé a la aplicación que querés usar y tocá INICIAR en el control flotante.",Toast.LENGTH_LONG).show();
            finish();
        } else if(requestCode==REQUEST_CAPTURE) {
            Toast.makeText(this,"No se concedió el permiso de captura.",Toast.LENGTH_LONG).show();
        }
    }
}
