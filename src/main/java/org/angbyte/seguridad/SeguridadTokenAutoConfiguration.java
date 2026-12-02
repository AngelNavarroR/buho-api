package org.angbyte.seguridad;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;

/** Registra {@link TokenUsuarioFilter} solo con {@code buho.seguridad.exigir-token=true}. */
@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass(name = "jakarta.servlet.Filter")
@ConditionalOnProperty(prefix = "buho.seguridad", name = "exigir-token", havingValue = "true")
@EnableConfigurationProperties(SeguridadTokenProperties.class)
public class SeguridadTokenAutoConfiguration {

    @Bean
    public FilterRegistrationBean<TokenUsuarioFilter> tokenUsuarioFilter(SeguridadTokenProperties props,
                                                                         ObjectProvider<VerificadorAcceso> verificador) {
        FilterRegistrationBean<TokenUsuarioFilter> registro = new FilterRegistrationBean<>(
                new TokenUsuarioFilter(props, verificador.getIfUnique()));
        registro.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
        registro.addUrlPatterns("/*");
        return registro;
    }
}
