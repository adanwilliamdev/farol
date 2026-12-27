package com.farol.api;

import com.farol.repository.MonitorRepository;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

/** Endpoint chamado por cron jobs; o token na URL é o segredo. */
@RestController
public class HeartbeatController {

    private final MonitorRepository monitors;

    public HeartbeatController(MonitorRepository monitors) {
        this.monitors = monitors;
    }

    @RequestMapping(value = "/api/v1/public/heartbeat/{token}",
            method = {RequestMethod.GET, RequestMethod.POST})
    public ResponseEntity<Void> ping(@PathVariable String token) {
        return monitors.registerHeartbeat(token) == 1
                ? ResponseEntity.noContent().build() : ResponseEntity.notFound().build();
    }
}
