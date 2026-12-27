package com.farol.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

import com.farol.ui.LoginView;
import com.vaadin.flow.spring.security.VaadinAwareSecurityContextHolderStrategyConfiguration;
import com.vaadin.flow.spring.security.VaadinSecurityConfigurer;

/**
 * Duas cadeias de segurança:
 * <ol>
 *   <li>{@code /api/**}: API REST stateless protegida por JWT (Bearer).</li>
 *   <li>Restante: interface Vaadin com login por formulário e sessão.</li>
 * </ol>
 */
@EnableWebSecurity
@Configuration
@Import(VaadinAwareSecurityContextHolderStrategyConfiguration.class)
public class SecurityConfig {

    @Bean
    @Order(1)
    SecurityFilterChain apiFilterChain(HttpSecurity http) throws Exception {
        http.securityMatcher("/api/**")
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a
                        .requestMatchers("/api/v1/auth/register",
                                "/api/v1/auth/login",
                                "/api/v1/auth/refresh",
                                "/api/v1/auth/logout",
                                "/api/v1/auth/forgot-password",
                                "/api/v1/auth/reset-password",
                                "/api/v1/public/**").permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(o -> o.jwt(Customizer.withDefaults()));
        return http.build();
    }

    @Bean
    SecurityFilterChain uiFilterChain(HttpSecurity http) throws Exception {
        // /health e /metrics ficam na porta de gerenciamento (management.server.port), não nesta cadeia.
        // /status/** é a página de status pública (somente leitura, sem login).
        http.authorizeHttpRequests(a -> a.requestMatchers("/health/**", "/styles.css", "/lumo/**",
                "/status/**",
                "/confirm-email",
                "/swagger-ui.html",
                "/swagger-ui/**",
                "/v3/api-docs/**").permitAll());
        http.csrf(c -> c.ignoringRequestMatchers("/confirm-email"));
        http.with(VaadinSecurityConfigurer.vaadin(), c -> c.loginView(LoginView.class));
        return http.build();
    }
}
