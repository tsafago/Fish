package fish.ui;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.tn5250j.framework.tn5250.Screen5250;
import static org.tn5250j.TN5250jConstants.*;

/** Web addresses in visible, protected host text. Only http and https are ever opened. */
final class TerminalLinks {
    private static final Pattern CANDIDATE=Pattern.compile("(?i)(?<![\\p{Alnum}@._/:-])(?:https?://|www\\.)[^\\s<>\"`{}|\\\\^]+");
    private static final int MAX_LENGTH=2048;

    record Link(int start,int length,String url,int foreground) {
        boolean contains(int cell) { return cell>=start && cell<start+length; }
    }

    /** Receives a validated http(s) address; tests replace it so no browser is started. */
    static volatile java.util.function.BiConsumer<URI,Consumer<String>> opener=
            Boolean.getBoolean("fish.testMode") ? (uri,failed) -> {} : TerminalLinks::browse;

    private TerminalLinks() {}

    static List<Link> find(Screen5250 screen,char[] text,char[] flags,char[] attributes,char[] colors) {
        int cols=screen.getColumns(),size=screen.getScreenLength();
        boolean[] excluded=new boolean[size];
        var fields=screen.getScreenFields();
        for (int i=0;i<fields.getSize();i++) {
            var field=fields.getField(i);
            int start=Math.max(0,field.startPos()),limit=Math.min(size,field.endPos()+1);
            // A click inside an input field places the cursor; it never follows typed text.
            if (start<limit && !field.isBypassField()) Arrays.fill(excluded,start,limit,true);
        }
        List<Link> links=new ArrayList<>();
        char[] line=new char[cols];
        for (int row=0;row<size;row+=cols) {
            boolean any=false;
            for (int col=0;col<cols;col++) {
                int pos=row+col;
                boolean hidden=excluded[pos] || attributes[pos]!=0 || (flags[pos]&EXTENDED_5250_NON_DSP)!=0 || text[pos]<=' ';
                line[col]=hidden ? ' ' : text[pos];
                any|=line[col]=='/' || line[col]=='.';
            }
            if (!any) continue;
            Matcher matcher=CANDIDATE.matcher(new String(line));
            while (matcher.find()) {
                String candidate=trim(matcher.group());
                String url=normalize(candidate);
                if (url!=null) links.add(new Link(row+matcher.start(),candidate.length(),url,
                        Math.min(15,colors[row+matcher.start()]&255)));
            }
        }
        return List.copyOf(links);
    }

    /** Sentence punctuation after an address is not part of it; a closing bracket is kept only when it was opened. */
    static String trim(String candidate) {
        int end=candidate.length();
        while (end>0) {
            char last=candidate.charAt(end-1);
            if (".,;:!?'*".indexOf(last)>=0) { end--; continue; }
            int close=")]".indexOf(last);
            if (close>=0) {
                char open="([".charAt(close);
                long opened=candidate.chars().limit(end).filter(c -> c==open).count();
                long closed=candidate.chars().limit(end).filter(c -> c==last).count();
                if (closed>opened) { end--; continue; }
            }
            break;
        }
        return candidate.substring(0,end);
    }

    /** Returns the address to open, or null when the text is not a usable http(s) link. */
    static String normalize(String candidate) {
        if (candidate.isEmpty() || candidate.length()>MAX_LENGTH) return null;
        String value=candidate.regionMatches(true,0,"www.",0,4) ? "http://"+candidate : candidate;
        try {
            URI uri=new URI(value);
            String scheme=uri.getScheme(),host=uri.getHost();
            if (scheme==null || host==null || host.isEmpty() || uri.getRawUserInfo()!=null) return null;
            if (!scheme.equalsIgnoreCase("http") && !scheme.equalsIgnoreCase("https")) return null;
            if (candidate.regionMatches(true,0,"www.",0,4) && host.indexOf('.',4)<0) return null;
            return uri.toASCIIString();
        } catch (URISyntaxException e) { return null; }
    }

    /** The failure callback may run on any thread. */
    static void open(Link link,Consumer<String> failed) {
        String url=normalize(link.url());
        if (url==null) { failed.accept("This link can't be opened."); return; }
        // The address itself came from the host screen, so only its kind is noted.
        fish.Log.detail(TerminalLinks.class,"Opening a web link ("+URI.create(url).getScheme()+") in the default browser");
        opener.accept(URI.create(url),failed);
    }

    private static void browse(URI uri,Consumer<String> failed) {
        Thread worker=new Thread(() -> {
            try { java.awt.Desktop.getDesktop().browse(uri); }
            catch (Exception | LinkageError e) {
                fish.Log.warn(TerminalLinks.class,"The default browser could not be started: "+e.getClass().getSimpleName());
                failed.accept("Windows couldn't open the link in your default browser.");
            }
        },"fish-open-link");
        worker.setDaemon(true);
        worker.start();
    }
}
