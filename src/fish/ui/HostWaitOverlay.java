package fish.ui;

import java.util.function.BooleanSupplier;
import javafx.animation.FadeTransition;
import javafx.animation.Interpolator;
import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.PauseTransition;
import javafx.animation.Timeline;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Circle;
import javafx.scene.shape.Rectangle;
import javafx.util.Duration;

/** Delayed feedback only; never drives terminal input or connection retries. */
final class HostWaitOverlay extends StackPane {
    static final Duration SLOW_HOST_DELAY=Duration.seconds(120);
    private final PauseTransition grace=new PauseTransition(Duration.seconds(1));
    private final PauseTransition escalation;
    private final FadeTransition fade=new FadeTransition(Duration.millis(150),this);
    private final Timeline pulse=new Timeline();
    private final Label message=new Label("The host is responding slowly or not at all.");
    private final Button reconnect=new Button("Reconnect");
    private final HBox dots=new HBox(6);
    private final Runnable motionChanged=this::refreshMotion;
    private final BooleanSupplier kiosk;
    private boolean waiting;

    HostWaitOverlay(Runnable retry,BooleanSupplier kiosk) {
        this(retry,kiosk,SLOW_HOST_DELAY);
    }

    HostWaitOverlay(Runnable retry,BooleanSupplier kiosk,Duration slowHostDelay) {
        escalation=new PauseTransition(slowHostDelay);
        this.kiosk=kiosk;
        setId("host-wait");
        setManaged(false);
        setVisible(false);
        setOpacity(0);
        setPickOnBounds(false);
        Rectangle clip=new Rectangle();
        clip.widthProperty().bind(widthProperty());
        clip.heightProperty().bind(heightProperty());
        setClip(clip);
        Region shade=new Region();
        shade.setStyle("-fx-background-color: rgba(99,105,115,0.28);");
        shade.setMouseTransparent(true);
        dots.setAlignment(Pos.CENTER);
        dots.setAccessibleRole(javafx.scene.AccessibleRole.PROGRESS_INDICATOR);
        dots.setAccessibleText("Waiting for host");
        dots.setMouseTransparent(true);
        for (int i=0;i<3;i++) {
            Circle dot=new Circle(3);
            dot.setStyle("-fx-fill: -fish-text;");
            dots.getChildren().add(dot);
            double offset=140*i;
            pulse.getKeyFrames().addAll(
                    new KeyFrame(Duration.millis(offset),new KeyValue(dot.opacityProperty(),0.55)),
                    new KeyFrame(Duration.millis(offset+240),new KeyValue(dot.opacityProperty(),1,Interpolator.EASE_BOTH)),
                    new KeyFrame(Duration.millis(offset+580),new KeyValue(dot.opacityProperty(),0.55,Interpolator.EASE_BOTH)));
        }
        pulse.setCycleCount(Timeline.INDEFINITE);
        reconnect.setOnAction(e -> {
            if (waiting && reconnect.isVisible() && !kiosk.getAsBoolean()) retry.run();
        });
        message.setWrapText(true);
        message.setTextAlignment(javafx.scene.text.TextAlignment.CENTER);
        message.setMouseTransparent(true);
        VBox feedback=new VBox(8,dots,message,reconnect);
        feedback.setAlignment(Pos.CENTER);
        feedback.setMaxSize(Region.USE_PREF_SIZE,Region.USE_PREF_SIZE);
        feedback.setPickOnBounds(false);
        feedback.getStyleClass().add("fish-host-wait-card");
        getChildren().addAll(shade,feedback);
        grace.setOnFinished(e -> {
            if (!waiting) return;
            setVisible(true);
            showOpacity(1);
            refreshMotion();
        });
        escalation.setOnFinished(e -> {
            if (waiting) showTimeout(true);
        });
        Ui.onMotionChanged(motionChanged);
        showTimeout(false);
    }

    void update(boolean value) {
        if (waiting==value) return;
        waiting=value;
        if (waiting) {
            grace.playFromStart();
            escalation.playFromStart();
        } else {
            grace.stop();
            escalation.stop();
            showTimeout(false);
            pulse.stop();
            if (isVisible()) showOpacity(0);
        }
    }

    private void showTimeout(boolean value) {
        message.setVisible(value);
        message.setManaged(value);
        refreshKiosk();
    }

    void refreshKiosk() {
        boolean allow=message.isVisible() && !kiosk.getAsBoolean();
        reconnect.setVisible(allow);
        reconnect.setManaged(allow);
    }

    private void showOpacity(double value) {
        fade.stop();
        fade.setOnFinished(null);
        if (!canAnimate()) {
            setOpacity(value);
            if (value==0) setVisible(false);
            return;
        }
        fade.setFromValue(getOpacity());
        fade.setToValue(value);
        fade.setInterpolator(Interpolator.EASE_OUT);
        if (value==0) fade.setOnFinished(e -> setVisible(false));
        fade.play();
    }

    private boolean canAnimate() {
        return Ui.canAnimate(this) && !javafx.application.Platform.getPreferences().isReducedMotion();
    }

    private void refreshMotion() {
        if (waiting && isVisible() && canAnimate()) pulse.play();
        else {
            pulse.stop();
            dots.getChildren().forEach(dot -> dot.setOpacity(0.8));
            if (fade.getStatus()==javafx.animation.Animation.Status.RUNNING) showOpacity(waiting ? 1 : 0);
        }
    }

    void dispose() {
        Ui.removeMotionListener(motionChanged);
        update(false);
        fade.stop();
        setVisible(false);
    }
}
