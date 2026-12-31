package de.mini4k.bruecke;

import java.util.Locale;

/** Flugdaten zu einer Videoaufnahme (seit 5.4): Untertitel (SRT) im Takt der Aufnahme und eine Spur (GPX). Ohne Android, damit pruefbar. */
final class Videodaten {
    final String name; private final StringBuilder srt=new StringBuilder(), gpx=new StringBuilder(); private int nr=0; private long letzte=-1;
    Videodaten(String name){ this.name=name; }
    static String zeit(long ms){ return String.format(Locale.ROOT,"%02d:%02d:%02d,%03d",ms/3600000,ms/60000%60,ms/1000%60,ms%1000); }
    /** Eine Zeile je Videosekunde; sek = Dauer der Aufnahme. iso = Uhrzeit in UTC (2026-12-30T12:00:00Z). false = diese Sekunde gibt es schon. */
    boolean punkt(long sek,String iso,double la,double lo,double hoehe,String text){ if(sek<=letzte||sek<0) return false; letzte=sek; nr++;
        srt.append(nr).append('\n').append(zeit(sek*1000)).append(" --> ").append(zeit(sek*1000+1000)).append('\n').append(text).append("\n\n");
        gpx.append(String.format(Locale.ROOT,"   <trkpt lat=\"%.7f\" lon=\"%.7f\"><ele>%.1f</ele><time>%s</time></trkpt>\n",la,lo,hoehe,iso)); return true; }
    int zahl(){ return nr; } String srt(){ return srt.toString(); }
    /** Hoehen in der Spur sind Meter ueber dem Startpunkt, nicht ueber dem Meer. */
    String gpx(){ return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<gpx version=\"1.1\" creator=\"Mini4K\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n <trk><name>"+name+"</name><trkseg>\n"+gpx+" </trkseg></trk>\n</gpx>\n"; }
}
