package com.farol.ui;



import com.vaadin.flow.component.notification.Notification;
import com.vaadin.flow.component.notification.NotificationVariant;
import com.vaadin.flow.component.textfield.IntegerField;

/** Utilitários compartilhados pelas telas do painel. */
final class UiKit {

    static final String MUTED = "var(--lumo-secondary-text-color)";

    private UiKit() {
    }

    static IntegerField intField(String label, int value, int min, int max) {
        IntegerField f = new IntegerField(label);
        f.setMin(min);
        f.setMax(max);
        f.setStepButtonsVisible(true);
        f.setValue(value);
        return f;
    }

    static void toast(String message, NotificationVariant variant) {
        Notification n = Notification.show(message, 4000, Notification.Position.TOP_END);
        n.addThemeVariants(variant);
    }
}
