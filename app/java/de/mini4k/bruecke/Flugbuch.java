package de.mini4k.bruecke;

import java.util.ArrayList;
import java.util.Locale;

/** Flugbuch und letzter bekannter Ort der Drohne (seit 5.4). Bleibt auf dem Geraet. Ohne Android, damit pruefbar. */
final class Flugbuch {
    static final int MAX=60;
    static final class Flug { long start; int sek, akkuVon, akkuBis; double hoch, weit, strecke; }
    final ArrayList<Flug> fluege=new ArrayList<>(); Flug jetzt; private double la0, lo0; private long letzt;
    /** Letzter bekannter Ort {Breite, Laenge, Hoehe} und wann (Wanduhr, ms); null = nie gesehen. */ double[] ort; long ortZeit;
    /** Alle 250 ms. zeit = Wanduhr in ms, daten = frische Flugdaten, weit = Entfernung zum Startpunkt oder -1. true = es gibt etwas zu sichern. */
    boolean takt(long zeit,boolean daten,boolean motoren,double la,double lo,double hoehe,double weit,int akku){ boolean neu=false;
        if(daten&&(la!=0||lo!=0)&&(ort==null||zeit-ortZeit>=2000||zeit<ortZeit)){ ort=new double[]{la,lo,hoehe}; ortZeit=zeit; neu=motoren; }
        if(daten&&motoren){ if(jetzt==null){ jetzt=new Flug(); jetzt.start=zeit; jetzt.akkuVon=akku; la0=la; lo0=lo; }
            if(la!=0||lo!=0){ if(la0==0&&lo0==0){ la0=la; lo0=lo; } double[] m=Flieger.meter(la0,lo0,la,lo); double s=Math.hypot(m[0],m[1]); if(s>=1){ if(s<200) jetzt.strecke+=s; la0=la; lo0=lo; } }       // ein Sprung ueber 200 m ist ein GPS-Fehler
            jetzt.hoch=Math.max(jetzt.hoch,hoehe); if(weit>=0) jetzt.weit=Math.max(jetzt.weit,weit); jetzt.sek=(int)Math.max(0,(zeit-jetzt.start)/1000); jetzt.akkuBis=akku; letzt=zeit; }
        else if(jetzt!=null&&(daten||zeit-letzt>30000)){ schliesse(); neu=true; }       // gelandet, oder 30 s keine Daten mehr
        return neu; }
    void schliesse(){ if(jetzt!=null&&jetzt.sek>=10){ fluege.add(0,jetzt); while(fluege.size()>MAX) fluege.remove(fluege.size()-1); } jetzt=null; }
    int gesamtSek(){ int s=0; for(Flug f:fluege) s+=f.sek; return s; } double gesamtM(){ double s=0; for(Flug f:fluege) s+=f.strecke; return s; }
    /** Eine Zeile je Flug, davor der letzte Ort. */
    String text(){ StringBuilder b=new StringBuilder(); if(ort!=null) b.append(String.format(Locale.ROOT,"ORT;%.7f;%.7f;%.1f;%d\n",ort[0],ort[1],ort[2],ortZeit)); for(Flug f:fluege) b.append(String.format(Locale.ROOT,"%d;%d;%.1f;%.1f;%.1f;%d;%d\n",f.start,f.sek,f.hoch,f.weit,f.strecke,f.akkuVon,f.akkuBis)); return b.toString(); }
    static Flugbuch lies(String s){ Flugbuch b=new Flugbuch(); if(s==null) return b; for(String z:s.split("\n")){ String[] t=z.trim().split(";"); try {
            if(t[0].equals("ORT")&&t.length>=5){ b.ort=new double[]{Double.parseDouble(t[1]),Double.parseDouble(t[2]),Double.parseDouble(t[3])}; b.ortZeit=Long.parseLong(t[4]); }
            else if(t.length>=7){ Flug f=new Flug(); f.start=Long.parseLong(t[0]); f.sek=Integer.parseInt(t[1]); f.hoch=Double.parseDouble(t[2]); f.weit=Double.parseDouble(t[3]); f.strecke=Double.parseDouble(t[4]); f.akkuVon=Integer.parseInt(t[5]); f.akkuBis=Integer.parseInt(t[6]); if(b.fluege.size()<MAX) b.fluege.add(f); } }
        catch(RuntimeException e){ /* kaputte Zeile ueberspringen */ } } return b; }
}
