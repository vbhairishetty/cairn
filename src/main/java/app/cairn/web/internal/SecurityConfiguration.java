package app.cairn.web.internal;

import jakarta.servlet.DispatcherType;
import java.util.EnumSet;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.firewall.RequestRejectedHandler;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;

/**
 * Single user, no login (design section 8): every request is allowed, with no login form, basic
 * auth or logout page. What protects Cairn is the local-network defenses configured here:
 *
 * <ul>
 *   <li>the Host check, the first servlet filter of all, so nothing reads a request body before it
 *       (TM-11);
 *   <li>CSRF with the token in a cookie the page script reads, echoed in X-XSRF-TOKEN (TM-06);
 *   <li>the security headers, with a Content-Security-Policy that allows only this server's own
 *       assets (TM-19).
 * </ul>
 *
 * A refusal by Spring Security is a problem detail.
 */
@Configuration(proxyBeanMethods = false)
class SecurityConfiguration {

  /**
   * Nothing is loaded from another host, and there are no inline scripts or styles. The last four
   * directives close routes the fetch directives do not cover.
   */
  static final String CONTENT_SECURITY_POLICY =
      "default-src 'self'; script-src 'self'; style-src 'self'; font-src 'self'; "
          + "img-src 'self'; connect-src 'self'; object-src 'none'; base-uri 'self'; "
          + "form-action 'self'; frame-ancestors 'none'";

  /** Answers a firewall rejection with a problem detail and the security headers. */
  @Bean
  RequestRejectedHandler requestRejectedHandler() {
    return new ProblemRequestRejectedHandler();
  }

  /**
   * The Host check is the first servlet filter, ahead of everything Spring Boot registers, so no
   * request body is read for a foreign Host (TM-11). It is not also in the security chain.
   */
  @Bean
  FilterRegistrationBean<HostHeaderFilter> hostHeaderFilter() {
    FilterRegistrationBean<HostHeaderFilter> registration =
        new FilterRegistrationBean<>(new HostHeaderFilter());
    registration.setDispatcherTypes(EnumSet.of(DispatcherType.REQUEST));
    registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
    return registration;
  }

  /** Adds the headers and the Host check to the container's error dispatch. */
  @Bean
  FilterRegistrationBean<ErrorDispatchFilter> errorDispatchFilter() {
    FilterRegistrationBean<ErrorDispatchFilter> registration =
        new FilterRegistrationBean<>(new ErrorDispatchFilter());
    registration.setDispatcherTypes(EnumSet.of(DispatcherType.ERROR));
    registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
    return registration;
  }

  @Bean
  SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
    // The script reads this cookie, so it is not HttpOnly. SameSite=Strict keeps other sites from
    // sending it at all.
    CookieCsrfTokenRepository tokens = CookieCsrfTokenRepository.withHttpOnlyFalse();
    tokens.setCookiePath("/");
    tokens.setCookieCustomizer(cookie -> cookie.sameSite("Strict"));

    return http.authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
        .formLogin(AbstractHttpConfigurer::disable)
        .httpBasic(AbstractHttpConfigurer::disable)
        .logout(AbstractHttpConfigurer::disable)
        .csrf(csrf ->
            csrf.csrfTokenRepository(tokens)
                .csrfTokenRequestHandler(new HeaderOnlyCsrfTokenRequestHandler()))
        .headers(headers ->
            headers
                .contentTypeOptions(options -> {})
                .frameOptions(frame -> frame.deny())
                .referrerPolicy(referrer -> referrer.policy(ReferrerPolicy.NO_REFERRER))
                .contentSecurityPolicy(csp -> csp.policyDirectives(CONTENT_SECURITY_POLICY)))
        .exceptionHandling(errors -> errors.accessDeniedHandler(new ProblemAccessDeniedHandler()))
        .build();
  }
}
