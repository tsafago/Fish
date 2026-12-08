package fish.ui;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.tn5250j.framework.tn5250.Screen5250;
import org.tn5250j.keyboard.KeyMnemonic;
import static org.tn5250j.TN5250jConstants.*;

final class FunctionKeyHints {
    private static final KeyMnemonic[] KEYS=new KeyMnemonic[25];
    static {
        for (int i=1;i<KEYS.length;i++) KEYS[i]=KeyMnemonic.valueOf("PF"+i);
    }

    record Target(int start,int length,KeyMnemonic key,boolean blinking,boolean padLeft,boolean padRight) {
        boolean contains(int cell) { return cell>=start && cell<start+length; }
    }

    private FunctionKeyHints() {}

    static List<Target> find(Screen5250 screen,char[] text,char[] flags,char[] attributes) {
        int cols=screen.getColumns(),size=screen.getScreenLength();
        char[] graphics=new char[size+1];
        screen.GetScreen(graphics,graphics.length,PLANE_EXTENDED_GRAPHIC);
        boolean[] excluded=new boolean[size];
        var fields=screen.getScreenFields();
        for (int i=0;i<fields.getSize();i++) {
            var field=fields.getField(i);
            int start=Math.max(0,field.startPos()),limit=Math.min(size,field.endPos()+1);
            if (start<limit && (!field.isBypassField() || field.isSelectionField()))
                Arrays.fill(excluded,start,limit,true);
        }
        for (int pos=0;pos<size;pos++) {
            excluded[pos]|=attributes[pos]!=0 || (flags[pos]&EXTENDED_5250_NON_DSP)!=0
                    || (graphics[pos]>=BUTTON_LEFT && graphics[pos]<=BUTTON_LAST);
        }
        List<Target> targets=new ArrayList<>();
        for (int row=0;row<size;row+=cols) {
            int limit=row+cols;
            int first=targets.size();
            for (int pos=row;pos+1<limit;pos++) {
                if (excluded[pos] || text[pos]!='F' || (pos>row && identifier(text,flags,attributes,pos-1))) continue;
                int next=pos+1;
                if (excluded[next] || text[next]<'1' || text[next]>'9') continue;
                int number=text[next++]-'0';
                if (next<limit && !excluded[next] && text[next]>='0' && text[next]<='9')
                    number=number*10+text[next++]-'0';
                if (number<KEYS.length && (next==limit || !identifier(text,flags,attributes,next)))
                    targets.add(new Target(pos,next-pos,KEYS[number],false,false,false));
            }
            for (int i=first;i<targets.size();i++) {
                var token=targets.get(i);
                int next=i+1<targets.size() ? targets.get(i+1).start : limit;
                int end=captionEnd(text,excluded,token.start+token.length,next);
                int targetFlags=0;
                for (int pos=token.start;pos<end;pos++) targetFlags|=flags[pos];
                targets.set(i,new Target(token.start,end-token.start,token.key,(targetFlags&EXTENDED_5250_BLINK)!=0,
                        token.start>row && open(text,excluded,attributes,token.start-1),
                        end<limit && open(text,excluded,attributes,end)));
            }
        }
        return List.copyOf(targets);
    }

    private static int captionEnd(char[] text,boolean[] excluded,int tokenEnd,int limit) {
        int pos=tokenEnd;
        if (pos<limit && blank(text,excluded,pos)) pos++;
        if (pos>=limit || excluded[pos] || (text[pos]!='=' && text[pos]!='-')) return tokenEnd;
        pos++;
        if (pos<limit && blank(text,excluded,pos)) pos++;
        if (pos>=limit || excluded[pos] || !Character.isLetterOrDigit(text[pos])) return tokenEnd;
        // Double spaces separate commands or columns. Never cross the next key or the row edge.
        int end=pos+1;
        while (end<limit && !excluded[end]) {
            if (blank(text,excluded,end) && (end+1==limit || excluded[end+1] || blank(text,excluded,end+1))) break;
            if (text[end]<' ' && text[end]!=0) break;
            end++;
        }
        return end;
    }

    /** Empty on screen: a blank, or the attribute position that precedes a field and always displays as one. */
    private static boolean open(char[] text,boolean[] excluded,char[] attributes,int pos) {
        return attributes[pos]!=0 || blank(text,excluded,pos);
    }

    private static boolean blank(char[] text,boolean[] excluded,int pos) {
        return !excluded[pos] && (text[pos]==0 || text[pos]==' ');
    }

    private static boolean identifier(char[] text,char[] flags,char[] attributes,int pos) {
        if (attributes[pos]!=0 || (flags[pos]&EXTENDED_5250_NON_DSP)!=0) return false;
        char ch=text[pos];
        int type=Character.getType(ch);
        return Character.isLetterOrDigit(ch) || type==Character.CONNECTOR_PUNCTUATION
                || type==Character.NON_SPACING_MARK || type==Character.COMBINING_SPACING_MARK;
    }
}
