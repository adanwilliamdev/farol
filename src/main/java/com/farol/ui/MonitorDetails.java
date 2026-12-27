package com.farol.ui;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.farol.dto.HistoryBucket;
import com.farol.dto.IncidentResponse;
import com.farol.dto.MonitorHistory;
import com.farol.dto.MonitorResponse;
import com.farol.service.ApiException;
import com.farol.service.MonitorService;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.Html;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.button.ButtonVariant;
import com.vaadin.flow.component.dialog.Dialog;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.html.Span;
import com.vaadin.flow.component.notification.NotificationVariant;
import com.vaadin.flow.component.orderedlayout.FlexComponent;
import com.vaadin.flow.component.orderedlayout.HorizontalLayout;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.textfield.IntegerField;
import com.vaadin.flow.component.datetimepicker.DateTimePicker;

/** Detalhes expandidos de um monitor: operação, gráficos e incidentes. */
class MonitorDetails {

    private final MonitorService monitorService;
    private final UUID userId;
    private final DateTimeFormatter dateTime;
    private final DateTimeFormatter hour;
    private final Runnable refresh;

    MonitorDetails(MonitorService monitorService, UUID userId, DateTimeFormatter dateTime,
                   DateTimeFormatter hour, Runnable refresh) {
        this.monitorService = monitorService;
        this.userId = userId;
        this.dateTime = dateTime;
        this.hour = hour;
        this.refresh = refresh;
    }

    Component build(MonitorResponse m) {
        MonitorHistory history = monitorService.history(userId, m.id(), 24, 60);
        List<IncidentResponse> incidents = monitorService.incidents(userId, m.id(), 5);

        Div details = new Div();
        details.getStyle().set("border-top", "1px dashed var(--lumo-contrast-20pct)")
                .set("padding", "var(--lumo-space-m) var(--lumo-space-xs)");

        details.add(buildOperations(m));

        if (history.buckets().isEmpty()) {
            Span none = new Span("Ainda não há checagens suficientes neste período para gerar o gráfico.");
            none.getStyle().set("color", UiKit.MUTED).set("font-size", "var(--lumo-font-size-xs)");
            details.add(none);
        } else {
            Div charts = new Div(uptimeChart(history), latencyChart(history));
            charts.getStyle().set("display", "grid")
                    .set("grid-template-columns", "repeat(auto-fit, minmax(260px, 1fr))").set("gap", "var(--lumo-space-m)");
            details.add(charts);
        }

        Span incidentsTitle = new Span("Últimos incidentes");
        incidentsTitle.getStyle().set("color", UiKit.MUTED).set("font-size", "var(--lumo-font-size-xs)")
                .set("font-weight", "500").set("display", "block").set("margin-top", "var(--lumo-space-m)");
        details.add(incidentsTitle);

        if (incidents.isEmpty()) {
            Span none = new Span("Nenhum incidente registrado.");
            none.getStyle().set("color", UiKit.MUTED).set("font-size", "var(--lumo-font-size-xs)");
            details.add(none);
        } else {
            for (IncidentResponse inc : incidents) {
                String period = dateTime.format(inc.startedAt())
                        + (inc.resolvedAt() != null
                            ? " → " + dateTime.format(inc.resolvedAt()) + " (" + humanDuration(inc.startedAt(), inc.resolvedAt()) + ")"
                            : " → em aberto (" + humanDuration(inc.startedAt(), Instant.now()) + ")");
                Span when = new Span(period);
                Span cause = new Span(inc.cause() == null ? "" : inc.cause());
                cause.getStyle().set("overflow", "hidden").set("text-overflow", "ellipsis").set("white-space", "nowrap");
                HorizontalLayout item = new HorizontalLayout(when, cause);
                item.setWidthFull();
                item.setJustifyContentMode(FlexComponent.JustifyContentMode.BETWEEN);
                item.getStyle().set("color", UiKit.MUTED).set("font-size", "var(--lumo-font-size-xs)");
                item.setAlignItems(FlexComponent.Alignment.CENTER);
                if (inc.resolvedAt() == null) {
                    if (inc.acknowledgedAt() == null) {
                        Button ack = new Button("Estou vendo",
                                e -> runAction(() -> monitorService.acknowledge(userId, m.id(), inc.id())));
                        ack.addThemeVariants(ButtonVariant.LUMO_SMALL);
                        item.add(ack);
                    } else {
                        item.add(new Span("Em análise desde " + dateTime.format(inc.acknowledgedAt())));
                    }
                }
                details.add(item);
            }
        }
        return details;
    }

    /** Manutenção, limiar de recuperação e validade do certificado. */
    private Component buildOperations(MonitorResponse m) {
        boolean inMaintenance = m.maintenanceUntil() != null && m.maintenanceUntil().isAfter(Instant.now());
        boolean scheduled = inMaintenance && m.maintenanceFrom() != null && m.maintenanceFrom().isAfter(Instant.now());

        Button maintenance = new Button(scheduled ? "Cancelar agendamento" : inMaintenance ? "Encerrar manutenção" : "Manutenção por 1 h",
                e -> runAction(() -> monitorService.setMaintenance(userId, m.id(), inMaintenance ? 0 : 60)));
        maintenance.addThemeVariants(ButtonVariant.LUMO_SMALL);

        IntegerField recovery = UiKit.intField("Sucessos para recuperar", m.recoveryThreshold(), 1, 10);
        recovery.addValueChangeListener(e -> {
            Integer v = e.getValue();
            if (e.isFromClient() && v != null && v >= 1 && v <= 10) {
                runAction(() -> monitorService.setRecoveryThreshold(userId, m.id(), v));
            }
        });

        Button schedule = new Button("Agendar manutenção", e -> openScheduleDialog(m));
        schedule.addThemeVariants(ButtonVariant.LUMO_SMALL, ButtonVariant.LUMO_TERTIARY);

        HorizontalLayout bar = new HorizontalLayout(maintenance, schedule, recovery);
        bar.setAlignItems(FlexComponent.Alignment.END);
        bar.getStyle().set("flex-wrap", "wrap").set("margin-bottom", "var(--lumo-space-m)");

        List<String> notes = new ArrayList<>();
        if (inMaintenance) {
            notes.add(scheduled
                    ? "Manutenção de " + dateTime.format(m.maintenanceFrom()) + " a " + dateTime.format(m.maintenanceUntil())
                    : "Em manutenção até " + dateTime.format(m.maintenanceUntil()));
        }
        if (m.sslExpiresAt() != null && m.url().startsWith("https://")) {
            long days = Duration.between(Instant.now(), m.sslExpiresAt()).toDays();
            notes.add(m.sslExpiresAt().isBefore(Instant.now()) ? "Certificado SSL vencido"
                    : "Certificado SSL expira em " + days + " dia(s)");
        }
        String heartbeat = monitorService.heartbeatPath(userId, m.id());
        if (heartbeat != null) {
            notes.add("Ao fim do job, chame " + heartbeat);
        }
        if (!notes.isEmpty()) {
            Span info = new Span(String.join(" · ", notes));
            info.getStyle().set("color", UiKit.MUTED).set("font-size", "var(--lumo-font-size-xs)");
            bar.add(info);
        }
        return bar;
    }

    private void openScheduleDialog(MonitorResponse m) {
        ZoneId zone = dateTime.getZone();
        DateTimePicker from = new DateTimePicker("Início");
        DateTimePicker until = new DateTimePicker("Fim");
        Dialog dialog = new Dialog(new VerticalLayout(from, until));
        dialog.setHeaderTitle("Agendar manutenção");
        Button save = new Button("Agendar", e -> {
            if (from.getValue() == null || until.getValue() == null) {
                UiKit.toast("Informe início e fim", NotificationVariant.LUMO_ERROR);
                return;
            }
            runAction(() -> monitorService.scheduleMaintenance(userId, m.id(),
                    from.getValue().atZone(zone).toInstant(), until.getValue().atZone(zone).toInstant()));
            dialog.close();
        });
        save.addThemeVariants(ButtonVariant.LUMO_PRIMARY);
        dialog.getFooter().add(new Button("Cancelar", e -> dialog.close()), save);
        dialog.open();
    }

    private void runAction(Runnable action) {
        try {
            action.run();
            UiKit.toast("Monitor atualizado", NotificationVariant.LUMO_SUCCESS);
        } catch (ApiException e) {
            UiKit.toast(e.getMessage(), NotificationVariant.LUMO_ERROR);
        }
        refresh.run();
    }

    private Component uptimeChart(MonitorHistory history) {
        List<Double> values = new ArrayList<>();
        List<String> colors = new ArrayList<>();
        List<String> tips = new ArrayList<>();
        for (HistoryBucket b : history.buckets()) {
            values.add(b.uptimePercent());
            colors.add(b.uptimePercent() >= 99.9 ? SvgCharts.UP : b.uptimePercent() >= 95 ? SvgCharts.WARN : SvgCharts.DOWN);
            tips.add(hour.format(b.bucketStart()) + " — " + b.uptimePercent() + "% (" + b.totalChecks() + " checagens)");
        }
        return chartBlock("Disponibilidade (%)", SvgCharts.bars(values, 100, colors, tips), history);
    }

    private Component latencyChart(MonitorHistory history) {
        List<Double> values = new ArrayList<>();
        List<String> colors = new ArrayList<>();
        List<String> tips = new ArrayList<>();
        double max = 1;
        for (HistoryBucket b : history.buckets()) {
            values.add(b.avgLatencyMs());
            colors.add(SvgCharts.PRIMARY);
            tips.add(hour.format(b.bucketStart()) + " — " + Math.round(b.avgLatencyMs()) + "ms médio (p95 "
                    + Math.round(b.p95LatencyMs()) + "ms)");
            max = Math.max(max, b.avgLatencyMs());
        }
        return chartBlock("Latência média (ms) — máx. " + Math.round(max) + "ms", SvgCharts.bars(values, max, colors, tips), history);
    }

    private Component chartBlock(String title, String svg, MonitorHistory history) {
        Span label = new Span(title);
        label.getStyle().set("color", UiKit.MUTED).set("font-size", "var(--lumo-font-size-xs)").set("font-weight", "500")
                .set("display", "block").set("margin-bottom", "var(--lumo-space-xs)");
        List<HistoryBucket> buckets = history.buckets();
        Span first = new Span(hour.format(buckets.get(0).bucketStart()));
        Span last = new Span(hour.format(buckets.get(buckets.size() - 1).bucketStart()));
        HorizontalLayout axis = new HorizontalLayout(first, last);
        axis.setWidthFull();
        axis.setJustifyContentMode(FlexComponent.JustifyContentMode.BETWEEN);
        axis.getStyle().set("color", UiKit.MUTED).set("font-size", "10px");
        return new Div(label, new Html("<div>" + svg + "</div>"), axis);
    }

    private static String humanDuration(Instant from, Instant to) {
        Duration d = Duration.between(from, to);
        long days = d.toDays();
        long hours = d.toHoursPart();
        long minutes = d.toMinutesPart();
        if (days > 0) {
            return days + " d " + hours + " h";
        }
        if (hours > 0) {
            return hours + " h " + minutes + " min";
        }
        return d.toMinutes() > 0 ? minutes + " min" : d.toSeconds() + " s";
    }
}
