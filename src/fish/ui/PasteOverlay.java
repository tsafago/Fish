package fish.ui;

import org.tn5250j.framework.tn5250.Screen5250;
import org.tn5250j.framework.tn5250.ScreenField;
import static org.tn5250j.TN5250jConstants.*;

final class PasteOverlay {
    final ScreenField[] cells;
    private final int cols,anchorCol;
    private int row,position;

    PasteOverlay(Screen5250 screen) {
        cols=screen.getColumns();
        position=screen.getCurrentPos()-1;
        row=position/cols;
        anchorCol=position%cols;
        cells=new ScreenField[screen.getScreenLength()];
        char[] flags=new char[cells.length+1],attrs=flags.clone(),graphics=flags.clone();
        screen.GetScreen(flags,flags.length,PLANE_EXTENDED);
        screen.GetScreen(attrs,attrs.length,PLANE_IS_ATTR_PLACE);
        screen.GetScreen(graphics,graphics.length,PLANE_EXTENDED_GRAPHIC);
        var fields=screen.getScreenFields();
        for (int i=0;i<fields.getSize();i++) {
            var f=fields.getField(i);
            // Auto Enter can submit a transaction during typing. Continued and signed fields have special cursor semantics.
            if (f.isBypassField() || f.isSelectionField() || f.isAutoEnter() || f.isContinued() || f.isSignedNumeric()) continue;
            for (int p=Math.max(0,f.startPos());p<=f.endPos() && p<cells.length;p++)
                if (attrs[p]==0 && (flags[p]&EXTENDED_5250_NON_DSP)==0
                        && (graphics[p]<BUTTON_LEFT || graphics[p]>BUTTON_LAST)) cells[p]=f;
        }
    }

    static final int NO_WRITE=-1, OVERFLOW=-2;

    int next(char ch) {
        if (ch=='\n') {
            position=++row*cols+anchorCol;
            return NO_WRITE;
        }
        int limit=Math.min(cells.length,(row+1)*cols);
        if (ch=='\t') {
            ScreenField current=position<limit ? cells[position] : null;
            while (position<limit && (cells[position]==null || cells[position]==current)) position++;
            return NO_WRITE;
        }
        if (ch==' ' && (position>=limit || cells[position]==null)) {
            if (position<limit) position++;
            return NO_WRITE;
        }
        while (position<limit && cells[position]==null) position++;
        return position<limit ? position++ : OVERFLOW;
    }
}
