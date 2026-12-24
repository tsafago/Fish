package fish.ui;

import java.util.function.Consumer;
import java.util.function.Function;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.ScrollEvent;
import javafx.scene.layout.*;
import javafx.scene.text.TextAlignment;
import javafx.stage.Stage;
import javafx.stage.Window;
import fish.model.KeyChord;

/**
 * Records one key combination. It exists only inside its own window. While it is waiting, the next key press or
 * turn of the mouse wheel anywhere in that window is the combination, wherever the pointer happens to be; once it
 * has one, the window's buttons work as usual. It never observes another window or field.
 */
public final class KeyRecorder extends VBox {
    private static final String WAITING="Press a key combination";
    private static final String HINT="Tab, Enter, Escape and the mouse wheel count too, with or without Ctrl, Shift and Alt. Alt+C cancels.";
    /** The area that shows the combination. It holds the keyboard focus while recording. */
    public final StackPane capture=new StackPane();
    private final Label shown=new Label(WAITING),note=new Label(HINT);
    private final Button again;
    private KeyChord chosen;
    /** The combination's key is still down; nothing else is taken until it comes up. */
    private boolean held;
    private Runnable captured=() -> {},cleared=() -> {},cancel=() -> {};
    private Function<KeyChord,String> usage=chord -> "";

    public KeyRecorder() {
        super(10);
        shown.getStyleClass().add("fish-key-capture-text");
        shown.setWrapText(true);
        shown.setTextAlignment(TextAlignment.CENTER);
        capture.getChildren().add(shown);
        capture.getStyleClass().add("fish-key-capture");
        capture.setFocusTraversable(true);
        capture.setAccessibleRole(javafx.scene.AccessibleRole.TEXT);
        capture.setAccessibleText(WAITING);
        capture.setOnMouseClicked(e -> capture.requestFocus());
        // Used on its own, the recorder listens where it has the focus; in its window, the window listens for it.
        capture.addEventHandler(KeyEvent.ANY,event -> { if (captureFxEvent(event)) event.consume(); });
        capture.addEventHandler(ScrollEvent.SCROLL,event -> { if (captureScrollEvent(event)) event.consume(); });
        note.setWrapText(true);
        note.getStyleClass().add("fish-setting-note");
        note.setMinHeight(34);
        note.setAlignment(Pos.TOP_LEFT);
        Ui.role(note,"muted");
        again=Ui.button("Record again",this::clear);
        again.setDisable(true);
        VBox.setVgrow(capture,Priority.ALWAYS);
        getChildren().addAll(capture,note);
    }

    Button againButton() { return again; }

    /** True once a combination is complete: recorded, and its key released. */
    public boolean recorded() { return chosen!=null && !held; }

    private void clear() {
        chosen=null; held=false;
        show(WAITING,HINT,false);
        again.setDisable(true);
        cleared.run();
        capture.requestFocus();
    }

    private void show(String text,String detail,boolean complete) {
        shown.setText(text);
        capture.setAccessibleText(text);
        note.setText(detail);
        capture.getStyleClass().remove("recorded");
        if (complete) capture.getStyleClass().add("recorded");
    }

    private void complete() {
        held=false;
        String detail=usage.apply(chosen);
        show(chosen.label(),detail==null ? "" : detail,true);
        again.setDisable(false);
        captured.run();
    }

    public boolean captureFxEvent(KeyEvent event) {
        int location=event.getCode()!=null && event.getCode().isKeypadKey()
                ? java.awt.event.KeyEvent.KEY_LOCATION_NUMPAD : java.awt.event.KeyEvent.KEY_LOCATION_STANDARD;
        return captureFxEvent(event,location);
    }

    /** True when the event was the recorder's: part of the combination, or a key held down while one is taken. */
    public boolean captureFxEvent(KeyEvent event,int location) {
        // A finished recording takes nothing more; Enter, Escape and Tab are the window's again.
        if (recorded()) return false;
        if (event.getEventType()==KeyEvent.KEY_PRESSED && KeyChord.actionKey(event.getCode())) {
            if (chosen==null && event.getCode()==KeyCode.C && event.isAltDown() && !event.isControlDown() && !event.isShiftDown() && !event.isMetaDown()) {
                cancel.run();
                return true;
            }
            if (chosen==null) {
                try {
                    chosen=KeyChord.from(event,location);
                    held=true;
                    show(chosen.label(),"",true);
                    // Should the release never arrive, Record again is the way out.
                    again.setDisable(false);
                } catch (IllegalArgumentException e) {
                    chosen=null;
                    show(WAITING,e.getMessage(),false);
                    return false;
                }
            }
            return true;
        } else if (event.getEventType()==KeyEvent.KEY_RELEASED && chosen!=null && KeyChord.actionKey(event.getCode())) {
            if (event.getCode().getCode()==chosen.code() && location==chosen.location()) complete();
            return true;
        } else if (event.getEventType()==KeyEvent.KEY_TYPED && chosen!=null) {
            return true;
        }
        return false;
    }

    /** A turn of the wheel is a combination by itself. Further turns are swallowed so that nothing scrolls. */
    public boolean captureScrollEvent(ScrollEvent event) {
        if (event==null || event.isInertia()) return false;
        if (chosen==null) {
            try {
                KeyChord wheel=KeyChord.from(event);
                if (wheel==null) return false;
                chosen=wheel;
                complete();
            } catch (IllegalArgumentException e) {
                chosen=null;
                show(WAITING,e.getMessage(),false);
                return false;
            }
        }
        return true;
    }

    public KeyChord chosen() { return chosen; }

    public static Stage dialog(Window owner,Consumer<KeyChord> accept) {
        return dialog(owner,null,chord -> "",accept);
    }

    /**
     * @param action the action the combination is for, named in the window; may be null
     * @param usage  says who has a combination now, shown under it before it is added
     * @param accept receives the combination when Add is chosen; the window then closes
     */
    public static Stage dialog(Window owner,String action,Function<KeyChord,String> usage,Consumer<KeyChord> accept) {
        KeyRecorder recorder=new KeyRecorder();
        recorder.usage=usage;
        Stage stage=Ui.dialogStage(owner,"Add a key combination",true);
        Button cancelBtn=Ui.button("Cancel",stage::close);
        Button okBtn=Ui.button("Add",() -> {
            if (!recorder.recorded()) return;
            accept.accept(recorder.chosen);
            stage.close();
        });
        okBtn.setDefaultButton(true);
        okBtn.setDisable(true);

        Region spacer=new Region();
        HBox.setHgrow(spacer,Priority.ALWAYS);
        HBox actions=new HBox(8,recorder.again,spacer,cancelBtn,okBtn);
        actions.setAlignment(Pos.CENTER_RIGHT);

        VBox body=new VBox(10);
        if (action!=null) {
            Label target=new Label("For "+action);
            target.getStyleClass().add("fish-setting-section");
            body.getChildren().add(target);
        }
        body.getChildren().add(recorder);
        VBox.setVgrow(recorder,Priority.ALWAYS);

        BorderPane wrapper=new BorderPane();
        wrapper.getStyleClass().add("fish-settings");
        wrapper.setPadding(new Insets(4,16,16,16));
        wrapper.setCenter(body);
        wrapper.setBottom(actions);
        BorderPane.setMargin(actions,new Insets(12,0,0,0));

        recorder.cancel=stage::close;
        recorder.captured=() -> {
            okBtn.setDisable(false);
            okBtn.requestFocus();
        };
        recorder.cleared=() -> okBtn.setDisable(true);

        Ui.decorateDialog(stage,wrapper,stage::close,480,action==null ? 236 : 262);
        // While it is waiting, the recorder comes first for the whole window: before the caption's Escape, before
        // a button's Enter or Space, and for the wheel wherever the pointer is.
        stage.addEventFilter(KeyEvent.ANY,event -> {
            if (recorder.captureFxEvent(event)) event.consume();
        });
        stage.addEventFilter(ScrollEvent.SCROLL,event -> {
            if (recorder.captureScrollEvent(event)) event.consume();
        });
        // A combination that takes the keyboard to another window never sends its release here.
        stage.focusedProperty().addListener((o,was,focused) -> { if (!focused && recorder.held) recorder.clear(); });
        stage.setOnShown(e -> recorder.capture.requestFocus());
        stage.getProperties().put("fish.recorder",recorder);
        stage.getProperties().put("fish.accept",okBtn);
        return stage;
    }
}
