package fish.ui;

import fish.model.Profile;
import java.awt.Color;
import java.util.function.Consumer;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;

/** Inline spectrum for choosing a custom terminal color by hue. */
final class PrimaryColorBar extends HBox {
    final Slider hue=new Slider(0,360,0);
    private String selected;
    private boolean syncing;

    PrimaryColorBar(Consumer<String> onPick) {
        super(10);
        setAlignment(Pos.CENTER_LEFT);
        hue.getStyleClass().add("fish-spectrum");
        hue.setAccessibleText("Primary color hue");
        hue.setTooltip(new Tooltip("Click or drag to choose a hue. Use the arrow keys to fine-tune."));
        hue.setBlockIncrement(1);
        hue.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(hue,Priority.ALWAYS);
        getStyleClass().add("fish-spectrum-field");
        getChildren().add(hue);
        setMinWidth(0);
        setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(this,Priority.ALWAYS);
        hue.valueProperty().addListener((o,old,v) -> {
            if (syncing) return;
            String next=Profile.formatCustomColor(Color.HSBtoRGB(Math.round(v.doubleValue())/360f,.72f,.93f));
            if (next.equals(selected)) return;
            update(next,false);
            onPick.accept(next);
        });
    }

    void setColor(String color) { update(color,true); }

    void setAvailable(boolean available) { setDisable(!available); }

    private void update(String color,boolean setHue) {
        syncing=true;
        try {
            selected=color;
            if (setHue) hue.setValue(HostPalette.hueOfRgb(Profile.parseCustomColor(color)));
            Ui.setStyleIfChanged(hue,"-fish-primary-ink: "+color+";");
        } finally { syncing=false; }
    }
}
