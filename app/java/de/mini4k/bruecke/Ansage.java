package de.mini4k.bruecke;

/** Entscheidet, was angesagt wird (seit 5.4), damit der Blick bei der Drohne bleiben kann. Ohne Android, damit pruefbar. */
final class Ansage {
    static final int[] AKKU={50,40,30,25,20,15,10,5};
    private int akkuStufe=-1, hochStufe=0, weitStufe=0; private boolean flog=false; private long letzt=-99999;
    private static int stufe(int akku){ int n=0; for(int a:AKKU) if(akku<=a) n++; return n; }
    /** Alle 250 ms. warnton = was der Warner gerade meldet. Liefert den Satz (deutsch, wird beim Sprechen uebersetzt) oder null. Warnungen sofort, alles andere hoechstens alle 3 s. */
    String pruefe(long t,boolean motoren,int akku,double hoehe,double weit,int warnton,boolean fuss){
        double hs=fuss?15.24:20, ws=fuss?152.4:100; int hz=fuss?50:20, wz=fuss?500:100;
        String s=warnton==Warner.ZIEL?"Ziel verloren":warnton==Warner.ENDE?"Automatik beendet":warnton==Warner.FUNK?"Keine Flugdaten":warnton==Warner.AKKU?"Akku "+akku+" Prozent. Jetzt zurückfliegen":null;
        if(!motoren){ flog=false; return s; }
        if(!flog){ flog=true; akkuStufe=akku>0?stufe(akku):-1; hochStufe=(int)Math.floor(Math.max(0,hoehe)/hs); weitStufe=(int)Math.floor(Math.max(0,weit)/ws); }
        if(s!=null){ letzt=t; if(warnton==Warner.AKKU&&akku>0) akkuStufe=Math.max(akkuStufe,stufe(akku)); return s; }
        if(t-letzt<3000) return null;
        if(akku>0){ int a=stufe(akku); if(akkuStufe<0) akkuStufe=a; else if(a>akkuStufe){ akkuStufe=a; letzt=t; return "Akku "+akku+" Prozent"; } }
        if(hoehe>=(hochStufe+1)*hs){ hochStufe=(int)Math.floor(hoehe/hs); letzt=t; return fuss?"Höhe "+hochStufe*hz+" Fuß":"Höhe "+hochStufe*hz+" Meter"; } if(hoehe<hochStufe*hs-hs/4) hochStufe=(int)Math.floor(Math.max(0,hoehe)/hs);
        if(weit>=(weitStufe+1)*ws){ weitStufe=(int)Math.floor(weit/ws); letzt=t; return fuss?"Entfernung "+weitStufe*wz+" Fuß":"Entfernung "+weitStufe*wz+" Meter"; } if(weit>=0&&weit<weitStufe*ws-ws/5) weitStufe=(int)Math.floor(weit/ws);
        return null; }
}
