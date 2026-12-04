package org.angbyte.seguridad;

import jakarta.servlet.Filter;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;

/** Registro de {@link TokenUsuarioFilter}: interruptor, clave obligatoria, bean propio y url-patterns. */
class SeguridadTokenAutoConfigurationTest {

    private static final String CLAVE = Base64.getEncoder().encodeToString(new byte[64]);

    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(SeguridadTokenAutoConfiguration.class));

    @Test
    void apagadoPorOmision() {
        runner.run(ctx -> assertThat(ctx).hasNotFailed().doesNotHaveBean("tokenUsuarioFilter"));
    }

    @Test
    void exigirTokenSinClaveNoArranca() {
        runner.withPropertyValues("buho.seguridad.exigir-token=true")
                .run(ctx -> assertThat(ctx).hasFailed().getFailure()
                        .hasRootCauseInstanceOf(IllegalStateException.class)
                        .rootCause().hasMessageContaining("buho.seguridad.jwt.secret"));
    }

    @Test
    void exigirTokenConClaveRegistraElFiltroEnTodo() {
        runner.withPropertyValues("buho.seguridad.exigir-token=true", "buho.seguridad.jwt.secret=" + CLAVE)
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed().hasBean("tokenUsuarioFilter");
                    FilterRegistrationBean<?> reg = ctx.getBean("tokenUsuarioFilter", FilterRegistrationBean.class);
                    assertThat(reg.getFilter()).isInstanceOf(TokenUsuarioFilter.class);
                    assertThat(reg.getUrlPatterns()).containsExactly("/*");
                });
    }

    @Test
    void urlPatternsConfigurables() {
        runner.withPropertyValues("buho.seguridad.exigir-token=true", "buho.seguridad.jwt.secret=" + CLAVE,
                        "buho.seguridad.url-patterns=/filters/*,/api/*")
                .run(ctx -> assertThat(ctx.getBean("tokenUsuarioFilter", FilterRegistrationBean.class).getUrlPatterns())
                        .containsExactlyInAnyOrder("/filters/*", "/api/*"));
    }

    @Test
    void filtroPropioConElMismoNombreReemplazaAlDeBuho() {
        runner.withUserConfiguration(FiltroPropio.class)
                .withPropertyValues("buho.seguridad.exigir-token=true", "buho.seguridad.jwt.secret=" + CLAVE)
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    assertThat(ctx.getBean("tokenUsuarioFilter")).isSameAs(FiltroPropio.REGISTRO);
                    assertThat(ctx.getBeansOfType(FilterRegistrationBean.class)).hasSize(1);
                });
    }

    @Configuration(proxyBeanMethods = false)
    static class FiltroPropio {
        static final FilterRegistrationBean<Filter> REGISTRO = new FilterRegistrationBean<>((rq, rs, ch) -> ch.doFilter(rq, rs));

        @Bean
        FilterRegistrationBean<Filter> tokenUsuarioFilter() {
            return REGISTRO;
        }
    }
}
