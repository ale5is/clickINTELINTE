package com.pavo.autocapture;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Small persistent diagnostic log that can be copied from the app UI. */
public final class DiagnosticLog {
    private static final String TAG = "AutoCapture";
    private static final String PREFS = "diagnostics";
    private static final String KEY = "log";
    private static final int MAX_CHARS = 120000;

    private DiagnosticLog() { }

    public static void i(Context context,String message) { write(context,Log.INFO,"I",message,null); }
    public static void w(Context context,String message) { write(context,Log.WARN,"W",message,null); }
    public static void w(Context context,String message,Throwable error) { write(context,Log.WARN,"W",message,error); }
    public static void e(Context context,String message) { write(context,Log.ERROR,"E",message,null); }
    public static void e(Context context,String message,Throwable error) { write(context,Log.ERROR,"E",message,error); }

    private static synchronized void write(Context context,int priority,String level,String message,Throwable error) {
        String timestamp=new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS",Locale.US).format(new Date());
        String entry=timestamp+" "+level+" "+message;
        if(error!=null) entry+="\n"+Log.getStackTraceString(error).trim();
        SharedPreferences prefs=context.getApplicationContext().getSharedPreferences(PREFS,Context.MODE_PRIVATE);
        String combined=prefs.getString(KEY,"")+entry+"\n";
        if(combined.length()>MAX_CHARS) {
            combined=combined.substring(combined.length()-MAX_CHARS);
            int firstLine=combined.indexOf('\n');
            if(firstLine>=0) combined=combined.substring(firstLine+1);
        }
        prefs.edit().putString(KEY,combined).commit();
        Log.println(priority,TAG,message+(error==null?"":"\n"+Log.getStackTraceString(error)));
    }

    public static String getLog(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS,Context.MODE_PRIVATE).getString(KEY,"");
    }

    public static String getTail(Context context,int maxLines) {
        String value=getLog(context);
        if(value.isEmpty()||maxLines<=0) return "";
        String[] lines=value.split("\\n");
        int start=Math.max(0,lines.length-maxLines);
        StringBuilder result=new StringBuilder();
        for(int i=start;i<lines.length;i++) result.append(lines[i]).append('\n');
        return result.toString().trim();
    }
}
