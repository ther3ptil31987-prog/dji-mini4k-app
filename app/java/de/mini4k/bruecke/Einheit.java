package de.mini4k.bruecke;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Fuss und Meilen (seit 5.4): rechnet Laengen und Tempo in fertigen Anzeigetexten um. Gerechnet und gespeichert wird immer metrisch. Ohne Android, damit pruefbar. */
final class Einheit {
    private static final Pattern P=Pattern.compile("(?:(?<![\\w.,])(-?\\d+(?:[.,]\\d+)?)(\\s?(?:bis|to|a|à|–|×)\\s?))?(?<![\\w.,])(-?\\d+(?:[.,]\\d+)?)(\\s?)(km/h|m/s|km|m)(?![\\w²³/])");
    private static final java.util.Map<String,String> merk=new java.util.concurrent.ConcurrentHashMap<>();
    /** punkt = Dezimalpunkt statt Komma, wenn die Zahl selbst keines zeigt. */
    static String um(String s,boolean punkt){ if(s==null||s.length()<3) return s; boolean ziffer=false; for(int i=0;i<s.length()&&!ziffer;i++) ziffer=Character.isDigit(s.charAt(i)); if(!ziffer) return s;
        String k=(punkt?"1":"0")+s, r=merk.get(k); if(r!=null) return r; Matcher m=P.matcher(s); StringBuffer b=new StringBuffer();
        while(m.find()){ String e=m.group(5); m.appendReplacement(b,Matcher.quoteReplacement((m.group(1)==null?"":zahl(m.group(1),e,punkt)+m.group(2))+zahl(m.group(3),e,punkt)+m.group(4)+(e.equals("m")?"ft":e.equals("km")?"mi":"mph"))); }
        r=m.appendTail(b).toString(); if(merk.size()>1500) merk.clear(); merk.put(k,r); return r; }
    private static String zahl(String z,String e,boolean punkt){ boolean komma=z.indexOf(',')>=0, bruch=komma||z.indexOf('.')>=0; double v=Double.parseDouble(z.replace(',','.'))*(e.equals("m")?3.28084:e.equals("m/s")?2.23694:0.621371);
        int st=e.equals("m")?(bruch&&Math.abs(v)<30?1:0):e.equals("km")?(bruch||Math.abs(v)<10?1:0):bruch?1:0; String r=String.format(Locale.ROOT,"%."+st+"f",v); if(r.startsWith("-")&&Double.parseDouble(r)==0) r=r.substring(1);
        return komma||!bruch&&!punkt?r.replace('.',','):r; }
}
