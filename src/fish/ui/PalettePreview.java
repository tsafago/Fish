package fish.ui;

import fish.model.ColorRole;
import java.util.Locale;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;

/** Sample words drawn in a terminal palette's colors on the terminal background. */
final class PalettePreview extends HBox {
    private static final String[] NAMES={"Primary","Header","Accent","Warning","Error"};
    private static final int[] SLOTS={2,1,3,6,4};
    private final Label[] samples=new Label[NAMES.length];
    private final String size;

    /** {@code compact} fits the five words into the narrower control column of the Profiles form. */
    PalettePreview(boolean compact) {
        super(compact ? 5 : 10);
        size=compact ? "10px" : "11.5px";
        setAlignment(Pos.CENTER_LEFT);
        setPadding(compact ? new Insets(5,7,5,7) : new Insets(4,10,4,10));
        setAccessibleText("Terminal color preview");
        for (int i=0;i<NAMES.length;i++) {
            getChildren().add(samples[i]=new Label(NAMES[i]));
            // A sample is a word in a color; cut short, it would be neither.
            samples[i].setMinWidth(USE_PREF_SIZE);
        }
    }

    /** Shows a preset name or custom color, dimmed when a custom app theme supplies the terminal colors instead. */
    void show(String palette,boolean overridden) {
        if (palette==null) return;
        java.awt.Color[] slots=HostPalette.colors(palette);
        Ui.setStyleIfChanged(this,String.format(Locale.ROOT,
                "-fx-background-color: #%06X; -fx-background-radius: 5px; -fx-border-color: #%06X; -fx-border-radius: 5px; -fx-border-width: 1px;",
                Ui.color(ColorRole.HOST_0).getRGB()&0xffffff,Ui.color(ColorRole.DIVIDER).getRGB()&0xffffff));
        for (int i=0;i<samples.length;i++) Ui.setStyleIfChanged(samples[i],String.format(Locale.ROOT,
                "-fx-font-family: 'Consolas'; -fx-font-size: %s; -fx-font-weight: bold; -fx-text-fill: #%06X;",
                size,slots[SLOTS[i]].getRGB()&0xffffff));
        setOpacity(overridden ? .55 : 1);
    }
}
