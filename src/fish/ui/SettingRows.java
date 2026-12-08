package fish.ui;

import javafx.beans.binding.Bindings;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.*;

/** The single Settings row: title, dotted leader, control. Every on/off setting is a switch. */
final class SettingRows {
    static final int GAP=10;
    static final double CONTROL_WIDTH=290;
    private SettingRows() {}

    /** A value control (field, list, slider) in the shared control column. */
    static HBox row(String title,Control input) { return row(title,input,input); }

    static HBox row(String title,Node container,Node target) {
        Label label=new Label(title);
        label.setLabelFor(target);
        if (target.getAccessibleText()==null) target.setAccessibleText(title);
        HBox box=row(label,container);
        if (container instanceof Region control) {
            control.setMinWidth(0);
            control.prefWidthProperty().bind(Bindings.min(CONTROL_WIDTH,
                    Bindings.max(0,box.widthProperty().subtract(2*GAP).multiply(.47))));
            control.setMaxWidth(Region.USE_PREF_SIZE);
        }
        return box;
    }

    /** A command or read-only value that keeps its own width at the row's right edge. */
    static HBox action(String title,Node control) {
        Label label=new Label(title);
        if (control instanceof Region region) region.setMinWidth(Region.USE_PREF_SIZE);
        return row(label,control);
    }

    static HBox row(Label label,Node control) {
        label.setMinWidth(0);
        label.setWrapText(true);
        Region leader=new Region();
        leader.getStyleClass().add("fish-setting-leader");
        leader.setMouseTransparent(true);
        leader.visibleProperty().bind(leader.widthProperty().greaterThanOrEqualTo(18));
        HBox.setHgrow(leader,Priority.ALWAYS);
        HBox box=new HBox(GAP,label,leader,control);
        box.setAlignment(Pos.CENTER_LEFT);
        box.getStyleClass().add("fish-setting-row");
        return box;
    }

    /** Presents a CheckBox as a switch; its text becomes the row title. */
    static HBox toggle(CheckBox input) {
        Label label=new Label(input.getText());
        label.setLabelFor(input);
        input.setAccessibleText(input.getText());
        input.setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
        // A labeled control's minimum width reserves room for a text ellipsis even with its text hidden.
        input.setMinWidth(Region.USE_PREF_SIZE);
        if (!input.getStyleClass().contains("fish-setting-switch")) input.getStyleClass().add("fish-setting-switch");
        label.disableProperty().bind(input.disabledProperty());
        label.setOnMouseClicked(e -> {
            if (e.getButton()==MouseButton.PRIMARY && !input.isDisabled()) {
                input.requestFocus();
                input.fire();
            }
        });
        return row(label,input);
    }

    /** Rows that only apply while their parent switch is on. */
    static VBox dependents(CheckBox parent,Node... rows) {
        VBox group=new VBox(rows);
        group.getStyleClass().add("fish-setting-dependents");
        group.visibleProperty().bind(parent.selectedProperty());
        group.managedProperty().bind(group.visibleProperty());
        return group;
    }

    /** A group heading; later groups on the same page are set apart from the rows above them. */
    static Label section(String name) {
        Label label=new Label(name);
        label.getStyleClass().add("fish-setting-section");
        label.setMaxWidth(Double.MAX_VALUE);
        return label;
    }

    static Label nextSection(String name) {
        Label label=section(name);
        VBox.setMargin(label,new Insets(14,0,0,0));
        return label;
    }

    static Label note(String value) {
        Label label=new Label(value);
        label.setWrapText(true);
        label.getStyleClass().add("fish-setting-note");
        Ui.role(label,"muted");
        return label;
    }

    /** Supporting text directly under the row it explains. */
    static VBox described(HBox row,Label note) {
        VBox.setMargin(note,new Insets(-4,0,6,0));
        return new VBox(row,note);
    }

    static void shown(Node node,boolean value) { node.setVisible(value); node.setManaged(value); }
}
