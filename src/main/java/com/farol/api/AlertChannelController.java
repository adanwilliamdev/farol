package com.farol.api;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import com.farol.service.AlertChannelService;
import com.fasterxml.jackson.annotation.JsonProperty;

@RestController
@RequestMapping("/api/v1")
public class AlertChannelController {

    public record NewChannel(String name, String type, String target) { }

    public record Assignment(@JsonProperty("channel_ids") List<UUID> channelIds) { }

    private final AlertChannelService service;

    public AlertChannelController(AlertChannelService service) {
        this.service = service;
    }

    @GetMapping("/channels")
    public List<AlertChannelService.Channel> list(@AuthenticationPrincipal Jwt jwt) {
        return service.list(CurrentUser.id(jwt));
    }

    @PostMapping("/channels")
    @ResponseStatus(HttpStatus.CREATED)
    public AlertChannelService.Channel create(@AuthenticationPrincipal Jwt jwt, @RequestBody NewChannel body) {
        return service.create(CurrentUser.id(jwt), body.name(), body.type(), body.target());
    }

    @DeleteMapping("/channels/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        service.delete(CurrentUser.id(jwt), id);
    }

    @PutMapping("/monitors/{id}/channels")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void assign(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @RequestBody Assignment body) {
        service.assign(CurrentUser.id(jwt), id, body.channelIds());
    }
}
