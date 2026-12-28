package com.pavo.autocapture;
import android.app.Service;
import android.content.Intent;
import android.graphics.*;
import android.os.*;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.*;
import android.widget.Toast;
public class TapPointSelectionService extends Service {
    private final Handler handler=new Handler(Looper.getMainLooper());private WindowManager wm;private SelectionView overlay;
    @Override public IBinder onBind(Intent i){return null;}
    @Override public int onStartCommand(Intent i,int flags,int id){
        if(!Settings.canDrawOverlays(this)){stopSelf();return START_NOT_STICKY;}
        try{
            wm=(WindowManager)getSystemService(WINDOW_SERVICE);overlay=new SelectionView();DisplayMetrics metrics=new DisplayMetrics();wm.getDefaultDisplay().getRealMetrics(metrics);
            WindowManager.LayoutParams p=new WindowManager.LayoutParams(metrics.widthPixels,metrics.heightPixels,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN|WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,PixelFormat.TRANSLUCENT);
            p.gravity=Gravity.TOP|Gravity.LEFT;wm.addView(overlay,p);
        }catch(Exception e){Toast.makeText(this,"No se pudo abrir la selección de zona: "+e.getMessage(),Toast.LENGTH_LONG).show();stopSelf();}
        return START_NOT_STICKY;
    }
    private final class SelectionView extends View {
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);private float sx=-1f,sy=-1f;private long downAt;
        SelectionView(){super(TapPointSelectionService.this);}
        @Override protected void onDraw(Canvas canvas){
            super.onDraw(canvas);canvas.drawColor(0x55000000);paint.setColor(Color.WHITE);paint.setTextSize(42f);paint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText("Tocá la zona que querés pulsar",getWidth()/2f,100f,paint);paint.setTextSize(26f);
            canvas.drawText("La posición se guardará para los próximos ciclos",getWidth()/2f,145f,paint);
            paint.setTextSize(22f);canvas.drawText("Tocá para guardar · mantené 1 s para cancelar",getWidth()/2f,185f,paint);
            if(sx>=0f){paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(6f);paint.setColor(Color.YELLOW);canvas.drawCircle(sx,sy,34f,paint);
                canvas.drawLine(sx-45f,sy,sx+45f,sy,paint);canvas.drawLine(sx,sy-45f,sx,sy+45f,paint);paint.setStyle(Paint.Style.FILL);
                paint.setTextSize(30f);canvas.drawText("Zona guardada",getWidth()/2f,getHeight()-90f,paint);}
        }
        @Override public boolean onTouchEvent(android.view.MotionEvent e){
            if(e.getAction()==android.view.MotionEvent.ACTION_DOWN){downAt=e.getEventTime();return true;}
            if(e.getAction()==android.view.MotionEvent.ACTION_UP){
                if(e.getEventTime()-downAt>900L){stopSelf();return true;}
                sx=Math.max(0f,Math.min(1f,e.getX()/Math.max(1f,getWidth())));
                sy=Math.max(0f,Math.min(1f,e.getY()/Math.max(1f,getHeight())));
                getSharedPreferences("settings",MODE_PRIVATE).edit().putFloat("tap_x",sx).putFloat("tap_y",sy).apply();
                Intent saved=new Intent(MainActivity.ACTION_POINT_SAVED);saved.setPackage(getPackageName());sendBroadcast(saved);
                invalidate();handler.postDelayed(()->stopSelf(),900L);return true;
            }return true;
        }
    }
    @Override public void onDestroy(){
        handler.removeCallbacksAndMessages(null);
        if(overlay!=null&&wm!=null){try{wm.removeView(overlay);}catch(Exception ignored){}}
        overlay=null;super.onDestroy();
    }
}