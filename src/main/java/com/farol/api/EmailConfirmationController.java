package com.farol.api;

import com.farol.service.EmailConfirmations;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** GET só mostra o botão: leitores automáticos de link não confirmam por engano. */
@RestController
public class EmailConfirmationController {

    private final EmailConfirmations confirmations;

    public EmailConfirmationController(EmailConfirmations confirmations) {
        this.confirmations = confirmations;
    }

    @GetMapping(value = "/confirm-email", produces = "text/html;charset=UTF-8")
    public String page(@RequestParam UUID token) {
        return "<!doctype html><meta name=viewport content='width=device-width'><h1>Farol</h1>"
                + "<form method=post action='/confirm-email?token=" + token + "'>"
                + "<button>Confirmar alertas neste e-mail</button></form>";
    }

    @PostMapping(value = "/confirm-email", produces = "text/html;charset=UTF-8")
    public String confirm(@RequestParam UUID token) {
        return "<!doctype html><meta charset=utf-8><h1>Farol</h1><p>"
                + (confirmations.confirm(token.toString()) ? "E-mail confirmado." : "Link inválido ou substituído.");
    }
}
