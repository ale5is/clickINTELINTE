package com.pavo.autocapture;

import android.app.Service;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.IBinder;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Toast;

public class CaptureRegionOverlayService extends Service {
    public static final String ACTION_CONFIGURE = "com.pavo.autocapture.REGION_CONFIGURE";
    public static final String ACTION_SHOW = "com.pavo.autocapture.REGION_SHOW";
    public static final String ACTION_HIDE = "com.pavo.autocapture.REGION_HIDE";
    public static final String ACTION_CLOSE = "com.pavo.autocapture.REGION_CLOSE";
    private WindowManager wm;
    private RegionView regionView;
    private WindowManager.LayoutParams params;
    private boolean editing;

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_SHOW : intent.getAction();
        if (ACTION_CLOSE.equals(action)) { removeOverlay(); stopSelf(); return START_NOT_STICKY; }
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return START_NOT_STICKY; }
        if (ACTION_HIDE.equals(action)) {
            if (regionView != null) regionView.setVisibility(View.INVISIBLE);
            return START_NOT_STICKY;
        }
        if (ACTION_CONFIGURE.equals(action)) showOverlay(true);
        else showOverlay(false);
        return START_STICKY;
    }

    private void showOverlay(boolean configure) {
        editing = configure;
        if (regionView == null) {
            wm = (WindowManager) getSystemService(WINDOW_SERVICE);
            DisplayMetrics dm = new DisplayMetrics();
            wm.getDefaultDisplay().getRealMetrics(dm);
            regionView = new RegionView();
            params = new WindowManager.LayoutParams(
                dm.widthPixels, dm.heightPixels, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE |
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN |
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                android.graphics.PixelFormat.TRANSLUCENT);
            params.gravity = Gravity.TOP | Gravity.LEFT;
            loadRegion();
            applyTouchMode();
            wm.addView(regionView, params);
        } else {
            regionView.setVisibility(View.VISIBLE);
            applyTouchMode();
            regionView.invalidate();
        }
    }

    private void applyTouchMode() {
        if (params == null || regionView == null) return;
        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE |
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN |
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        if (!editing) flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        params.flags = flags;
        try { wm.updateViewLayout(regionView, params); } catch (Exception ignored) { }
    }

    private void loadRegion() {
        android.content.SharedPreferences p = getSharedPreferences("settings", MODE_PRIVATE);
        regionView.left = p.getFloat("region_left", 0f);
        regionView.top = p.getFloat("region_top", 0f);
        regionView.right = p.getFloat("region_right", 1f);
        regionView.bottom = p.getFloat("region_bottom", 1f);
        regionView.normalize();
    }

    private void saveRegion() {
        regionView.normalize();
        getSharedPreferences("settings", MODE_PRIVATE).edit()
            .putFloat("region_left", regionView.left).putFloat("region_top", regionView.top)
            .putFloat("region_right", regionView.right).putFloat("region_bottom", regionView.bottom).apply();
    }

    private void removeOverlay() {
        if (regionView != null && wm != null) {
            try { wm.removeView(regionView); } catch (Exception ignored) { }
        }
        regionView = null;
    }

    private final class RegionView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        float left, top, right = 1f, bottom = 1f;
        private int dragMode;
        private float downX, downY, startL, startT, startR, startB;
        private static final float HANDLE = 72f;
        private static final float MIN_SIZE = 0.08f;

        RegionView() { super(CaptureRegionOverlayService.this); setLayerType(View.LAYER_TYPE_SOFTWARE, null); }

        void normalize() {
            left = clamp(left); top = clamp(top); right = clamp(right); bottom = clamp(bottom);
            if (right - left < MIN_SIZE) right = Math.min(1f, left + MIN_SIZE);
            if (bottom - top < MIN_SIZE) bottom = Math.min(1f, top + MIN_SIZE);
            if (right - left < MIN_SIZE) left = Math.max(0f, right - MIN_SIZE);
            if (bottom - top < MIN_SIZE) top = Math.max(0f, bottom - MIN_SIZE);
        }
        private float clamp(float v) { return Math.max(0f, Math.min(1f, v)); }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth(), h = getHeight();
            float l = left * w, t = top * h, r = right * w, b = bottom * h;
            if (editing) {
                paint.setColor(0x66000000); paint.setStyle(Paint.Style.FILL);
                Path mask = new Path(); mask.setFillType(Path.FillType.EVEN_ODD);
                mask.addRect(0, 0, w, h, Path.Direction.CW); mask.addRect(l, t, r, b, Path.Direction.CW);
                canvas.drawPath(mask, paint);
            }
            paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(editing ? 5f : 3f);
            paint.setColor(editing ? Color.YELLOW : Color.CYAN);
            canvas.drawRect(l, t, r, b, paint);
            paint.setStyle(Paint.Style.FILL); paint.setColor(editing ? Color.YELLOW : Color.CYAN);
            float radius = editing ? 15f : 9f;
            canvas.drawCircle(l, t, radius, paint); canvas.drawCircle(r, t, radius, paint);
            canvas.drawCircle(l, b, radius, paint); canvas.drawCircle(r, b, radius, paint);
            paint.setColor(Color.WHITE); paint.setTextAlign(Paint.Align.CENTER); paint.setTextSize(28f);
            if (editing) {
                canvas.drawText("Arrastrá el centro para mover", w / 2f, Math.max(42f, t - 52f), paint);
                canvas.drawText("Arrastrá una esquina para ajustar · soltá para guardar", w / 2f, Math.min(h - 28f, b + 42f), paint);
            } else {
                canvas.drawText("ZONA DE CAPTURA", (l + r) / 2f, Math.max(34f, t + 34f), paint);
            }
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (!editing) return false;
            float x = e.getX(), y = e.getY(), w = Math.max(1f, getWidth()), h = Math.max(1f, getHeight());
            if (e.getAction() == MotionEvent.ACTION_DOWN) {
                downX = x; downY = y; startL = left; startT = top; startR = right; startB = bottom;
                float l = left * w, t = top * h, r = right * w, b = bottom * h;
                if (distance(x,y,l,t) < HANDLE) dragMode = 1;
                else if (distance(x,y,r,t) < HANDLE) dragMode = 2;
                else if (distance(x,y,l,b) < HANDLE) dragMode = 3;
                else if (distance(x,y,r,b) < HANDLE) dragMode = 4;
                else dragMode = 5;
                return true;
            }
            if (e.getAction() == MotionEvent.ACTION_MOVE) {
                float dx = (x - downX) / w, dy = (y - downY) / h;
                if (dragMode == 5) {
                    float width = startR - startL, height = startB - startT;
                    left = clamp(startL + dx); top = clamp(startT + dy);
                    left = Math.min(left, 1f - width); top = Math.min(top, 1f - height);
                    right = left + width; bottom = top + height;
                } else {
                    left = startL; top = startT; right = startR; bottom = startB;
                    if (dragMode == 1 || dragMode == 3) left = clamp(startL + dx);
                    if (dragMode == 2 || dragMode == 4) right = clamp(startR + dx);
                    if (dragMode == 1 || dragMode == 2) top = clamp(startT + dy);
                    if (dragMode == 3 || dragMode == 4) bottom = clamp(startB + dy);
                    normalize();
                }
                invalidate(); return true;
            }
            if (e.getAction() == MotionEvent.ACTION_UP) {
                normalize(); saveRegion(); editing = false; applyTouchMode(); invalidate();
                Toast.makeText(CaptureRegionOverlayService.this, "Zona de recorte guardada", Toast.LENGTH_SHORT).show();
                return true;
            }
            return true;
        }
        private float distance(float x1,float y1,float x2,float y2) {
            float dx=x1-x2, dy=y1-y2; return (float)Math.sqrt(dx*dx+dy*dy);
        }
    }

    @Override public void onDestroy() { removeOverlay(); super.onDestroy(); }
}
