package lk.aak.agency.config;

import lk.aak.agency.security.jwt.JwtAuthenticationFilter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

/**
 * Stateless, JWT-secured chain for the REST API consumed by the standalone frontend.
 * Deliberately separate from SecurityConfig's session/CSRF chain used by the Thymeleaf pages -
 * the two apps have very different auth models and shouldn't be tangled together.
 */
@Configuration
public class ApiSecurityConfig {

    private final UserDetailsService userDetailsService;
    private final PasswordEncoder passwordEncoder;
    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final String allowedOrigins;

    public ApiSecurityConfig(
            UserDetailsService userDetailsService,
            PasswordEncoder passwordEncoder,
            JwtAuthenticationFilter jwtAuthenticationFilter,
            @Value("${app.cors.allowed-origins}") String allowedOrigins) {

        this.userDetailsService = userDetailsService;
        this.passwordEncoder = passwordEncoder;
        this.jwtAuthenticationFilter = jwtAuthenticationFilter;
        this.allowedOrigins = allowedOrigins;
    }

    @Bean
    public AuthenticationManager authenticationManager() {

        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(userDetailsService);
        provider.setPasswordEncoder(passwordEncoder);

        return new org.springframework.security.authentication.ProviderManager(provider);
    }

    @Bean
    @Order(1)
    public SecurityFilterChain apiSecurityFilterChain(HttpSecurity http) throws Exception {

        http
                .securityMatcher("/api/**")
                .cors(cors -> cors.configurationSource(corsConfigurationSource()))
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers("/api/auth/login", "/api/auth/refresh", "/api/auth/logout").permitAll()
                        /*
                         * Who am I / change my password: every logged-in user needs these,
                         * whatever their role (a driver's login can still change its password).
                         */
                        .requestMatchers("/api/auth/**").authenticated()
                        /*
                         * Scanning a shop's QR code without being logged in only returns the shop
                         * name - no other customer data is exposed on this public path.
                         */
                        .requestMatchers("/api/v1/customers/scan/*/preview").permitAll()
                        /*
                         * The Gmail script has no login: it proves itself with a long secret token that the
                         * controller checks (and the address does not exist at all while no token is set).
                         * It can only create a DRAFT purchase invoice from a CBL PDF.
                         */
                        .requestMatchers(HttpMethod.POST, "/api/v1/purchase-invoices/email-intake",
                                "/api/v1/purchase-invoices/email-intake/unread", "/api/v1/purchase-invoices/email-intake/heartbeat").permitAll()
                        /* The CBL e-mail box (what arrived, what needs attention): office and owner only, never a sales rep. */
                        .requestMatchers("/api/v1/cbl-email-intake/**").hasAnyRole("ADMIN", "OFFICE")
                        /* Load requests: owner and office (never a sales rep). The connector has no login: its addresses check a secret token themselves. */
                        .requestMatchers("/api/v1/load-requests/**").hasAnyRole("ADMIN", "OFFICE")
                        .requestMatchers("/api/v1/stock/**").hasAnyRole("ADMIN", "OFFICE")
                        .requestMatchers("/api/v1/today/**").hasAnyRole("ADMIN", "OFFICE")
                        /* Credit-bill follow-up: owner and office (never a sales rep). */
                        .requestMatchers("/api/v1/credit-bills/**").hasAnyRole("ADMIN", "OFFICE")
                        .requestMatchers("/api/v1/cash-sheets/**").hasAnyRole("ADMIN", "OFFICE")
                        .requestMatchers("/api/v1/connector/**").permitAll()
                        /* The Control module: the dashboard (acknowledging, signing) is the owner's; the portal is owner and office. */
                        .requestMatchers("/api/v1/control/dashboard/**").hasRole("ADMIN")
                        .requestMatchers("/api/v1/control/**").hasAnyRole("ADMIN", "OFFICE")
                        .requestMatchers("/api/v1/users/**", "/api/v1/audit-log/**").hasRole("ADMIN")
                        /*
                         * Approving or rejecting a return changes stock and what is owed, so it is
                         * the owner's decision (same as the old screens). Listed before the
                         * office rule below; office can still create returns and add items.
                         */
                        .requestMatchers(HttpMethod.POST,
                                "/api/v1/shop-returns/*/approve", "/api/v1/shop-returns/*/reject",
                                "/api/v1/supplier-returns/*/approve", "/api/v1/supplier-returns/*/reject")
                        .hasRole("ADMIN")
                        .requestMatchers("/api/v1/customers/**", "/api/v1/sales-invoices/**")
                        .hasAnyRole("ADMIN", "OFFICE", "SALES_REP")
                        /*
                         * SALES_REP needs to browse the product catalog (read-only) to pick line
                         * items when creating a sales invoice - but can't create/edit/delete products.
                         */
                        .requestMatchers(HttpMethod.GET, "/api/v1/products/**")
                        .hasAnyRole("ADMIN", "OFFICE", "SALES_REP")
                        /*
                         * The stock count per product, read-only: a rep billing a shop from the phone
                         * needs to see what is in stock. The rest of Inventory (and every other stock
                         * screen) stays office/owner only. Listed before the /inventory/** rule below.
                         */
                        .requestMatchers(HttpMethod.GET, "/api/v1/inventory/availability")
                        .hasAnyRole("ADMIN", "OFFICE", "SALES_REP")
                        .requestMatchers(
                                "/api/v1/products/**",
                                "/api/v1/purchase-invoices/**",
                                "/api/v1/payments/**",
                                "/api/v1/inventory/**",
                                "/api/v1/stock-adjustments/**",
                                "/api/v1/stock-batches/**",
                                "/api/v1/supplier-credit-notes/**",
                                "/api/v1/cheques/**",
                                "/api/v1/collections/**",
                                "/api/v1/shop-returns/**",
                                "/api/v1/supplier-returns/**",
                                "/api/v1/employees/**",
                                "/api/v1/attendance/**",
                                "/api/v1/advances/**",
                                "/api/v1/salary/**",
                                "/api/v1/vehicles/**",
                                "/api/v1/routes/**",
                                "/api/v1/delivery-trips/**",
                                "/api/v1/reports/**"
                        ).hasAnyRole("ADMIN", "OFFICE")
                        /*
                         * Anything under /api/v1 not listed above (the dashboard, anything added
                         * later) is for the three working roles only - never a DRIVER, a mistyped
                         * role or an unknown one. Everything else is closed.
                         */
                        .requestMatchers("/api/v1/**").hasAnyRole("ADMIN", "OFFICE", "SALES_REP")
                        .anyRequest().denyAll()
                )
                .exceptionHandling(handling -> handling
                        .authenticationEntryPoint((request, response, authException) -> {
                            response.setStatus(401);
                            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                            response.getWriter().write("{\"message\":\"Authentication is required.\"}");
                        })
                        .accessDeniedHandler((request, response, accessDeniedException) -> {
                            response.setStatus(403);
                            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                            response.getWriter().write("{\"message\":\"You do not have permission to perform this action.\"}");
                        })
                )
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    private CorsConfigurationSource corsConfigurationSource() {

        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(List.of(allowedOrigins.split(",")));
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("Authorization", "Content-Type"));
        configuration.setAllowCredentials(true);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", configuration);

        return source;
    }
}
