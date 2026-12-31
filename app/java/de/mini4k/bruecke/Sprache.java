package de.mini4k.bruecke;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;

/** Anzeigesprache der App: Auswahl, Laden, Beschriften und Umschalten im laufenden Betrieb (die Verbindung zum Controller bleibt dabei stehen). Das Woerterbuch ist Woerter + assets/sprachen.txt. */
final class Sprache {
    /** Ansichten, die ihren Text selbst zeichnen. */ interface Neu { void neu(); }
    private static final int TEXT=0x7f7f0001, SAG=0x7f7f0002, GROESSE=0x7f7f0003;
    /** 0 = Deutsch, sonst Stelle in Woerter.KURZ */ static volatile int nr=0; private static volatile Woerter w=null;
    /** Gemerkte Wahl, -1 = wie am Geraet. */
    static int wahl(Context c){ return c.getSharedPreferences("app",0).getInt("sprache",-1); }
    static void merke(Context c,int n){ c.getSharedPreferences("app",0).edit().putInt("sprache",n).apply(); lade(c); }
    static synchronized void lade(Context c){ int n=wahl(c); if(n<0||n>=Woerter.KURZ.length){ String g=java.util.Locale.getDefault().getLanguage(); n=1; for(int i=0;i<Woerter.KURZ.length;i++) if(Woerter.KURZ[i].equals(g)) n=i; }
        if(n==nr&&(n==0||w!=null)) return; Woerter x=null; if(n>0) try(BufferedReader r=new BufferedReader(new InputStreamReader(c.getAssets().open("sprachen.txt"),"UTF-8"))){ x=new Woerter(r,n); } catch(IOException e){ Protokoll.e(MainActivity.TAG,"SPRACHE",e); n=0; } w=x; nr=n; }

    /** Uebersetzt; eine Bedeutungsmarke (Laden§Profil) faellt immer weg. */
    /** Fuss und Meilen statt Meter (seit 5.4). Nur die Anzeige: gerechnet und gespeichert wird metrisch. */ static volatile boolean fuss=false;
    static String t(String s){ Woerter x=w; String r=x==null?s:x.t(s); int i=r==null?-1:r.indexOf('§'); if(i>=0) r=r.substring(0,i); return fuss?Einheit.um(r,nr==1):r; }
    /** Nur die Zahlen anpassen (118,5 oder 118.5). */
    static String z(String s){ Woerter x=w; String r=x==null?s:x.zahlen(s); return fuss?Einheit.um(r,nr==1):r; }

    static void setze(TextView v,String s){ if(s==null) s=""; if(s.equals(v.getTag(TEXT))) return; v.setTag(TEXT,s); zeig(v,s); }
    private static void zeig(TextView v,String s){ String x=t(s); if(v instanceof Button) passe((Button)v,x); v.setText(x); }
    /** Der deutsche Text einer Ansicht. */
    static String original(TextView v){ Object o=v.getTag(TEXT); return o==null?"":(String)o; }
    static void sag(View v,String s){ if(s.equals(v.getTag(SAG))) return; v.setTag(SAG,s); v.setContentDescription(t(s)); }
    /** Schriftgroesse eines Knopfs. Deutsch passt ueberall; in den anderen Sprachen schrumpft sie, bis der Text hineingeht. */
    static void groesse(Button b,float sp){ Object o=b.getTag(GROESSE); if(o!=null&&(Float)o==sp) return; b.setTag(GROESSE,sp); passe(b,b.getText().toString()); }
    private static void passe(Button b,String x){ Object o=b.getTag(GROESSE); float g=o==null?14:(Float)o; if(android.os.Build.VERSION.SDK_INT<26){ b.setTextSize(g); return; } b.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE); b.setTextSize(g);
        if(nr!=0){ b.setMaxLines(x.indexOf(' ')<0?1:2); b.setAutoSizeTextTypeUniformWithConfiguration(8,Math.max(9,Math.round(g)),1,android.util.TypedValue.COMPLEX_UNIT_SP); } else b.setMaxLines(Integer.MAX_VALUE); }

    /** Nach dem Umschalten alles neu beschriften. */
    static void neu(View v){ if(v instanceof TextView){ Object o=v.getTag(TEXT); if(o!=null) zeig((TextView)v,(String)o); } Object o=v.getTag(SAG); if(o!=null) v.setContentDescription(t((String)o)); if(v instanceof Neu) ((Neu)v).neu(); if(v instanceof ViewGroup) for(int i=0;i<((ViewGroup)v).getChildCount();i++) neu(((ViewGroup)v).getChildAt(i)); v.invalidate(); }
}
