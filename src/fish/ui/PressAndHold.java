package fish.ui;

import javafx.animation.Animation;
import javafx.animation.PauseTransition;
import javafx.scene.control.ButtonBase;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.util.Duration;

/**
 * Something a button does only when it is pressed and kept down for a while. A shorter press is the button's
 * ordinary click and nothing else; a hold that has run its course is not also a click when it is let go. Moving
 * off the button, letting go, disabling it or taking it out of its window ends the wait.
 */
final class PressAndHold {
    /** Long enough that nobody arrives at it by a slow click. */
    static final Duration HOLD=Duration.seconds(3);
    private final PauseTransition wait;
    private boolean down,held;

    static PressAndHold on(ButtonBase button,Duration time,Runnable action) { return new PressAndHold(button,time,action); }

    private PressAndHold(ButtonBase button,Duration time,Runnable action) {
        wait=new PauseTransition(time);
        wait.setOnFinished(e -> {
            if (!down || button.isDisabled() || button.getScene()==null) return;
            held=true;
            button.disarm();
            action.run();
        });
        button.addEventFilter(MouseEvent.MOUSE_PRESSED,e -> {
            held=false;
            down=e.getButton()==MouseButton.PRIMARY && !button.isDisabled();
            if (down) wait.playFromStart(); else wait.stop();
        });
        button.addEventFilter(MouseEvent.MOUSE_EXITED,e -> stop());
        button.addEventFilter(MouseEvent.MOUSE_RELEASED,e -> {
            stop();
            if (!held) return;
            // The hold already did its work; letting go must not press the button as well.
            held=false;
            button.disarm();
            e.consume();
        });
        button.sceneProperty().addListener((o,was,scene) -> { if (scene==null) stop(); });
        button.disabledProperty().addListener((o,was,disabled) -> { if (disabled) stop(); });
    }

    private void stop() { down=false; wait.stop(); }
    /** True while a press is being timed. */
    boolean waiting() { return wait.getStatus()==Animation.Status.RUNNING; }
}
