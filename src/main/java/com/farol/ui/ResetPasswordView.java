package com.farol.ui;

import com.vaadin.flow.server.VaadinRequest;
import com.farol.config.IpRateLimitFilter;
import java.util.List;

import com.farol.service.ApiException;
import com.farol.service.PasswordResetService;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.html.H2;
import com.vaadin.flow.component.html.Paragraph;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.textfield.EmailField;
import com.vaadin.flow.component.textfield.PasswordField;
import com.vaadin.flow.router.BeforeEnterEvent;
import com.vaadin.flow.router.BeforeEnterObserver;
import com.vaadin.flow.router.PageTitle;
import com.vaadin.flow.router.Route;
import com.vaadin.flow.router.RouterLink;
import com.vaadin.flow.server.auth.AnonymousAllowed;

@Route("reset-password")
@PageTitle("Redefinir senha | Farol")
@AnonymousAllowed
public class ResetPasswordView extends VerticalLayout implements BeforeEnterObserver {

    private final PasswordResetService service;
    private final IpRateLimitFilter limiter;

    public ResetPasswordView(PasswordResetService service, IpRateLimitFilter limiter) {
        this.limiter = limiter;
        this.service = service;
        setAlignItems(Alignment.CENTER);
    }

    @Override
    public void beforeEnter(BeforeEnterEvent event) {
        removeAll();
        String token = event.getLocation().getQueryParameters().getParameters()
                .getOrDefault("token", List.of("")).get(0);
        Paragraph message = new Paragraph();
        add(new H2("Redefinir senha"));
        if (token.isBlank()) {
            EmailField email = new EmailField("E-mail da conta");
            add(email, new Button("Enviar link", e -> {
                if (!limiter.tryAcquire(VaadinRequest.getCurrent().getRemoteAddr())) {
                    message.setText("Muitas tentativas. Aguarde um minuto.");
                    return;
                }
                service.request(email.getValue());
                message.setText("Se houver uma conta com este e-mail, o link será enviado.");
            }));
        } else {
            PasswordField password = new PasswordField("Nova senha");
            add(password, new Button("Salvar", e -> {
                if (!limiter.tryAcquire(VaadinRequest.getCurrent().getRemoteAddr())) {
                    message.setText("Muitas tentativas. Aguarde um minuto.");
                    return;
                }
                try {
                    service.reset(token, password.getValue());
                    message.setText("Senha alterada. Você já pode entrar.");
                } catch (ApiException ex) {
                    message.setText(ex.getMessage());
                }
            }));
        }
        add(message, new RouterLink("Voltar ao login", LoginView.class));
    }
}
