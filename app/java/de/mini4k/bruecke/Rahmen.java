package de.mini4k.bruecke;

import android.graphics.*;
import android.view.MotionEvent;
import android.view.View;
import java.util.List;

/** Rahmen ueber dem Livebild. Tippen waehlt ein erkanntes Objekt, Aufziehen eines Rahmens waehlt auch Unbekanntes. */
final class Rahmen extends View {
    static final int GRUEN=0xff37d67a, GELB=0xffffb02e, ROT=0xffff5a5f; private final MainActivity m; private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG); private final float d; private float x0,y0,x1,y1; private boolean zieht=false; private final DashPathEffect strich;
    Rahmen(MainActivity m){ super(m); this.m=m; d=getResources().getDisplayMetrics().density; strich=new DashPathEffect(new float[]{8*d,6*d},0); Sprache.sag(this,"Livebild: Ziel antippen oder Rahmen aufziehen"); }
    @Override public boolean onTouchEvent(MotionEvent e){ Sehen s=m.sicht.sehen; if(!m.sicht.an||s==null||m.joyStrom&&!m.spot) return false; float x=Math.max(0,Math.min(getWidth(),e.getX())), y=Math.max(0,Math.min(getHeight(),e.getY())); int a=e.getActionMasked();
        if(a==MotionEvent.ACTION_DOWN){ x0=x1=x; y0=y1=y; zieht=true; } else if(a==MotionEvent.ACTION_MOVE&&zieht){ x1=x; y1=y; } else if(a==MotionEvent.ACTION_POINTER_DOWN||a==MotionEvent.ACTION_CANCEL) zieht=false;
        else if(a==MotionEvent.ACTION_UP&&zieht){ zieht=false; float w=getWidth(),h=getHeight(), bw=Math.abs(x-x0), bh=Math.abs(y-y0); if(bw<14*d&&bh<14*d) s.waehle(x0/w,y0/h,0,0); else if(bw>=16*d&&bh>=16*d) s.waehle(Math.min(x,x0)/w,Math.min(y,y0)/h,bw/w,bh/h); else m.sys("Rahmen zu klein"); }
        invalidate(); return true; }
    @Override protected void onDraw(Canvas c){ Sicht si=m.sicht; Sehen s=si.sehen; if(!si.an||s==null||m.joyStrom&&!m.spot) return; float W=getWidth(), H=getHeight(); long jetzt=MainActivity.uhr(); int zu=s.spuren.zustand(); Spuren.Spur ziel=s.spuren.ziel(); Verfolger v=si.verfolger();
        if(jetzt-m.livebild.letztesMs<1500) for(Spuren.Spur q:s.spuren.sichtbar(s.letztesBild)) if(q!=ziel){ kasten(c,q,W,H,zu==Spuren.UNSICHER?GELB:0xe6ffffff,1.6f*d,false); schild(c,Sprache.t(Fund.NAME[q.art]+" "+q.nr),q.x*W-q.w*W/2,q.y*H-q.h*H/2,0x99101418,0xffffffff); }
        if(ziel!=null){ int f=zu==Spuren.VERFOLGT?GRUEN:GELB; kasten(c,ziel,W,H,f,3*d,true); double ab=v!=null?v.abstand:0; schild(c,Sprache.t(Fund.NAME[ziel.art]+" "+ziel.nr)+(ab>0?"  "+Math.round(ab)+" m":""),ziel.x*W-ziel.w*W/2,ziel.y*H-ziel.h*H/2,f,0xff101418); }
        else if(zu==Spuren.SUCHT||zu==Spuren.UNSICHER){ float[] q=s.spuren.erwartet(); if(q[0]>0&&q[0]<1&&q[1]>0&&q[1]<1){ p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2*d); p.setColor(GELB); p.setPathEffect(strich); float w=Math.max(24*d,q[2]*W), h=Math.max(24*d,q[3]*H); c.drawRoundRect(q[0]*W-w/2,q[1]*H-h/2,q[0]*W+w/2,q[1]*H+h/2,6*d,6*d,p); p.setPathEffect(null); } }
        if(zieht&&(Math.abs(x1-x0)>6*d||Math.abs(y1-y0)>6*d)){ p.setStyle(Paint.Style.FILL); p.setColor(0x331f7ae0); c.drawRect(Math.min(x0,x1),Math.min(y0,y1),Math.max(x0,x1),Math.max(y0,y1),p); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2*d); p.setColor(MainActivity.BLAU); c.drawRect(Math.min(x0,x1),Math.min(y0,y1),Math.max(x0,x1),Math.max(y0,y1),p); } }
    /** Nur die Ecken: verdeckt vom Objekt so wenig wie moeglich. */
    private void kasten(Canvas c,Spuren.Spur q,float W,float H,int f,float b,boolean dick){ float x1=(q.x-q.w/2)*W, y1=(q.y-q.h/2)*H, x2=(q.x+q.w/2)*W, y2=(q.y+q.h/2)*H, l=Math.max(6*d,Math.min(dick?22*d:14*d,Math.min(x2-x1,y2-y1)*0.3f)); p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND);
        for(int i=0;i<2;i++){ p.setStrokeWidth(i==0?b+2*d:b); p.setColor(i==0?0x66000000:f); ecke(c,x1,y1,l,l); ecke(c,x2,y1,-l,l); ecke(c,x1,y2,l,-l); ecke(c,x2,y2,-l,-l); } }
    private void ecke(Canvas c,float x,float y,float a,float b){ c.drawLine(x,y,x+a,y,p); c.drawLine(x,y,x,y+b,p); }
    private void schild(Canvas c,String t,float x,float y,int grund,int schrift){ p.setTypeface(Schrift.FETT); p.setTextSize(12*d); p.setTextAlign(Paint.Align.LEFT); float b=p.measureText(t)+12*d; x=Math.max(2*d,Math.min(getWidth()-b-2*d,x)); y=y<52*d?52*d:y-5*d; p.setStyle(Paint.Style.FILL); p.setColor(grund); c.drawRoundRect(x,y-18*d,x+b,y,5*d,5*d,p); p.setColor(schrift); c.drawText(t,x+6*d,y-5*d,p); }
}
