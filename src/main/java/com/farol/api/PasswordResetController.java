package com.farol.api;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.farol.service.PasswordResetService;

@RestController
@RequestMapping("/api/v1/auth")
public class PasswordResetController {

    public record Forgot(String email) { }

    public record Reset(String token, String password) { }

    private final PasswordResetService service;

    public PasswordResetController(PasswordResetService service) {
        this.service = service;
    }

    @PostMapping("/forgot-password")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void forgot(@RequestBody Forgot body) {
        service.request(body.email());
    }

    @PostMapping("/reset-password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reset(@RequestBody Reset body) {
        service.reset(body.token(), body.password());
    }
}
