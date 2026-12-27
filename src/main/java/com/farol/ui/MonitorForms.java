package com.farol.ui;

import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import com.farol.dto.MonitorRequest;
import com.farol.dto.MonitorUpdateRequest;
import com.farol.dto.MonitorResponse;
import com.farol.service.ApiException;
import com.farol.service.MonitorService;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.button.ButtonVariant;
import com.vaadin.flow.component.details.Details;
import com.vaadin.flow.component.dialog.Dialog;
import com.vaadin.flow.component.formlayout.FormLayout;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.notification.NotificationVariant;
import com.vaadin.flow.component.textfield.EmailField;
import com.vaadin.flow.component.textfield.IntegerField;
import com.vaadin.flow.component.textfield.TextField;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;

/** Formulário de criação e diálogo de edição de monitores. */
class MonitorForms {

    private final MonitorService monitorService;
    private final Validator validator;
    private final UUID userId;
    private final Runnable refresh;
    private final Consumer<Boolean> showForm;

    private final TextField nameField = new TextField("Nome");
    private final TextField urlField = new TextField("URL");
    private final IntegerField intervalField = new IntegerField("Intervalo (s)");
    private final IntegerField thresholdField = new IntegerField("Falhas até declarar offline");
    private final IntegerField timeoutField = new IntegerField("Timeout (s)");
    private final IntegerField statusField = new IntegerField("Status HTTP esperado");
    private final TextField webhookField = new TextField("Webhook (Slack/Discord)");
    private final EmailField emailField = new EmailField("E-mail para alertas");

    MonitorForms(MonitorService monitorService, Validator validator, UUID userId, Runnable refresh,
                 Consumer<Boolean> showForm) {
        this.monitorService = monitorService;
        this.validator = validator;
        this.userId = userId;
        this.refresh = refresh;
        this.showForm = showForm;
    }

    void buildCreateForm(Div formCard) {
        nameField.setPlaceholder("api-principal");
        nameField.setRequiredIndicatorVisible(true);
        urlField.setPlaceholder("https://api.exemplo.com/health tcp://, dns:// ou heartbeat://");
        urlField.setRequiredIndicatorVisible(true);
        intervalField.setValue(60);
        intervalField.setMin(30);
        intervalField.setMax(3600);
        intervalField.setStepButtonsVisible(true);
        intervalField.setHelperText("Cada monitor pode ter seu próprio intervalo (mín. 30s).");
        thresholdField.setValue(2);
        thresholdField.setMin(1);
        thresholdField.setMax(10);
        thresholdField.setStepButtonsVisible(true);
        thresholdField.setHelperText("Evita falso positivo por uma falha isolada (flapping).");
        timeoutField.setValue(5);
        timeoutField.setMin(1);
        timeoutField.setMax(60);
        timeoutField.setStepButtonsVisible(true);
        statusField.setValue(200);
        statusField.setMin(100);
        statusField.setMax(599);
        webhookField.setPlaceholder("https://hooks.slack.com/...");
        emailField.setPlaceholder("time@empresa.com");
        emailField.setHelperText("Alertas começam depois que o endereço confirmar pelo link que enviamos.");

        FormLayout advancedForm = new FormLayout(thresholdField, timeoutField, statusField, webhookField, emailField);
        advancedForm.setResponsiveSteps(new FormLayout.ResponsiveStep("0", 1),
                new FormLayout.ResponsiveStep("600px", 3));
        Details advanced = new Details("Opções avançadas (sensibilidade e notificações)", advancedForm);

        Button create = new Button("Criar monitor");
        create.addThemeVariants(ButtonVariant.LUMO_PRIMARY);
        create.addClickListener(e -> createMonitor());

        FormLayout form = new FormLayout();
        form.setResponsiveSteps(new FormLayout.ResponsiveStep("0", 1), new FormLayout.ResponsiveStep("600px", 3));
        form.add(nameField, urlField, intervalField);
        form.setColspan(nameField, 1);
        form.add(advanced, 3);
        form.add(create, 3);

        formCard.add(form);
        formCard.setVisible(false);
    }

    private void createMonitor() {
        MonitorRequest request = new MonitorRequest(
                nameField.getValue().trim(),
                urlField.getValue().trim(),
                intervalField.getValue(),
                timeoutField.getValue(),
                statusField.getValue(),
                null,
                thresholdField.getValue(),
                blankToNull(webhookField.getValue()),
                blankToNull(emailField.getValue()));

        Set<ConstraintViolation<MonitorRequest>> violations = validator.validate(request);
        if (!violations.isEmpty()) {
            UiKit.toast(violations.iterator().next().getMessage(), NotificationVariant.LUMO_ERROR);
            return;
        }
        try {
            monitorService.create(userId, request);
        } catch (ApiException e) {
            UiKit.toast(e.getMessage(), NotificationVariant.LUMO_ERROR);
            return;
        }
        UiKit.toast("Monitor criado com sucesso!", NotificationVariant.LUMO_SUCCESS);
        nameField.clear();
        urlField.clear();
        webhookField.clear();
        emailField.clear();
        intervalField.setValue(60);
        thresholdField.setValue(2);
        timeoutField.setValue(5);
        statusField.setValue(200);
        showForm.accept(false);
        refresh.run();
    }

    void openEditDialog(MonitorResponse m) {
        Dialog dialog = new Dialog();
        dialog.setHeaderTitle("Editar monitor");
        dialog.setWidth("560px");
        dialog.setMaxWidth("95vw");

        TextField name = new TextField("Nome");
        name.setValue(m.name());
        TextField url = new TextField("URL");
        url.setValue(m.url());
        IntegerField interval = UiKit.intField("Intervalo (s)", m.intervalSeconds(), 30, 3600);
        IntegerField timeout = UiKit.intField("Timeout (s)", m.timeoutSeconds(), 1, 60);
        IntegerField status = UiKit.intField("Status HTTP esperado", m.expectedStatusCode(), 100, 599);
        IntegerField threshold = UiKit.intField("Falhas até declarar offline", m.failureThreshold(), 1, 10);
        TextField webhook = new TextField("Webhook (Slack/Discord)");
        webhook.setValue(m.notifyWebhookUrl() == null ? "" : m.notifyWebhookUrl());
        EmailField email = new EmailField("E-mail para alertas");
        email.setValue(m.notifyEmail() == null ? "" : m.notifyEmail());

        FormLayout form = new FormLayout(name, url, interval, timeout, status, threshold, webhook, email);
        form.setResponsiveSteps(new FormLayout.ResponsiveStep("0", 1), new FormLayout.ResponsiveStep("480px", 2));
        form.setColspan(name, 2);
        form.setColspan(url, 2);
        form.setColspan(webhook, 2);
        form.setColspan(email, 2);

        Button save = new Button("Salvar", e -> {
            // string vazia em webhook/e-mail remove o valor (semântica do PATCH)
            MonitorUpdateRequest request = new MonitorUpdateRequest(name.getValue().trim(), url.getValue().trim(),
                    interval.getValue(), timeout.getValue(), status.getValue(), null, threshold.getValue(),
                    webhook.getValue().trim(), email.getValue().trim());
            Set<ConstraintViolation<MonitorUpdateRequest>> violations = validator.validate(request);
            if (!violations.isEmpty()) {
                UiKit.toast(violations.iterator().next().getMessage(), NotificationVariant.LUMO_ERROR);
                return;
            }
            try {
                monitorService.update(userId, m.id(), request);
            } catch (ApiException ex) {
                UiKit.toast(ex.getMessage(), NotificationVariant.LUMO_ERROR);
                return;
            }
            dialog.close();
            UiKit.toast("Monitor atualizado", NotificationVariant.LUMO_SUCCESS);
            refresh.run();
        });
        save.addThemeVariants(ButtonVariant.LUMO_PRIMARY);
        Button cancel = new Button("Cancelar", e -> dialog.close());

        dialog.add(form);
        dialog.getFooter().add(cancel, save);
        dialog.open();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
