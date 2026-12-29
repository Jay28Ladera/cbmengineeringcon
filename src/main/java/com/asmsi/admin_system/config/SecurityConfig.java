package com.asmsi.admin_system.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;

import com.asmsi.admin_system.repository.UserRepository;
import com.asmsi.admin_system.service.AccessService;
import com.asmsi.admin_system.service.UserService;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    private final UserService userService;
    private final BCryptPasswordEncoder passwordEncoder;
    private final UserRepository userRepository;
    private final AccessService accessService;
    private final com.asmsi.admin_system.service.LoginStepService loginSteps;

    public SecurityConfig(UserService userService, BCryptPasswordEncoder passwordEncoder,
                          UserRepository userRepository, AccessService accessService,
                          com.asmsi.admin_system.service.LoginStepService loginSteps) {
        this.loginSteps = loginSteps;
        this.userService = userService;
        this.passwordEncoder = passwordEncoder;
        this.userRepository = userRepository;
        this.accessService = accessService;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                // Reload a signed-in person's account after an admin changes it (see PrincipalRefreshFilter).
                .addFilterBefore(new PrincipalRefreshFilter(userRepository, accessService), AnonymousAuthenticationFilter.class)
                // Second step: only the code page opens until the code is entered.
                .addFilterBefore(new LoginStepFilter(), AnonymousAuthenticationFilter.class)
                // The live chat connection (SockJS) posts its frames without the form token; it still needs
                // a signed-in session, and only the portal's own pages may open it (see ChatSocketConfig).
                .csrf(csrf -> csrf.ignoringRequestMatchers("/api/**", "/iclock/**", "/chat-ws/**"))
                .authorizeHttpRequests(auth -> auth
                        // Public website, sign-in pages and static files
                        .requestMatchers(
                                "/", "/login", "/signup", "/request-account",
                                "/forget-password", "/forgot-password", "/reset-password", "/activate",
                                "/inquiries/public", "/Clients/public",
                                // A client opening the quotation link from their email (the random link is the key)
                                "/q/**", "/sb/**",
                                // An employee or subcontractor reading and signing a memo or contract, the same way
                                "/m/**", "/c/**",
                                // Job applications from the website, and leave, loan and cash advance requests by company ID
                                "/apply", "/employee-requests", "/employee-requests/lookup", "/leave-form",
                                "/css/**", "/js/**", "/images/**", "/vendor/**", "/webjars/**",
                                "/favicon.ico", "/error",
                                // Attendance machines push their logs here (checked by serial number, see AdmsController)
                                "/iclock/**")
                        .permitAll()
                        // User approval and administration: admins only
                        .requestMatchers("/users/**", "/Admin/**").hasAnyRole("ADMIN", "CEO")
                        .anyRequest().authenticated())
                .formLogin(form -> form
                        .loginPage("/login")
                        .successHandler((request, response, auth) -> {
                            String next = "/home";
                            if (auth.getPrincipal() instanceof com.asmsi.admin_system.entity.User u && loginSteps.needed(u.getId())
                                    && !loginSteps.knownDevice(u, request)) {
                                var session = request.getSession();
                                session.setAttribute(com.asmsi.admin_system.service.LoginStepService.PENDING, Boolean.TRUE);
                                session.removeAttribute(com.asmsi.admin_system.service.LoginStepService.SEND_ERROR);
                                if (!loginSteps.of(u.getId()).isApp() && loginSteps.sendCode(u, session) != null)
                                    session.setAttribute(com.asmsi.admin_system.service.LoginStepService.SEND_ERROR, Boolean.TRUE);
                                next = "/login/code";
                            }
                            response.sendRedirect(request.getContextPath() + next);
                        })
                        .permitAll())
                .logout(logout -> logout
                        .logoutUrl("/logout")
                        .logoutSuccessUrl("/login?logout")
                        .permitAll());

        return http.build();
    }

    @Bean
    public AuthenticationProvider authenticationProvider() {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider();
        provider.setUserDetailsService(userService);
        provider.setPasswordEncoder(passwordEncoder);
        return provider;
    }

    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration authenticationConfiguration)
            throws Exception {
        return authenticationConfiguration.getAuthenticationManager();
    }
}
