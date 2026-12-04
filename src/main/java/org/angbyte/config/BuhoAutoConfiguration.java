package org.angbyte.config;

import jakarta.persistence.EntityManagerFactory;
import jakarta.servlet.http.HttpServletRequest;
import org.angbyte.repositories.BuhoPersistable;
import org.angbyte.repositories.BuhoPersistableImpl;
import org.angbyte.resources.BuhoApi;
import org.angbyte.service.BuhoService;
import org.angbyte.utils.BuhoCache;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration;
import org.springframework.boot.autoconfigure.orm.jpa.HibernatePropertiesCustomizer;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Registra el API de búsquedas solo en aplicaciones web servlet con JPA (un {@link EntityManagerFactory}).
 * Cada bean se puede reemplazar declarando uno propio del mismo tipo. Los ajustes de Hibernate
 * ({@code putIfAbsent}) se apagan con {@code buho.hibernate.ajustes=false}.
 */
@AutoConfiguration(after = HibernateJpaAutoConfiguration.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass({RestController.class, HttpServletRequest.class, EntityManagerFactory.class})
@ConditionalOnBean(EntityManagerFactory.class)
@EnableConfigurationProperties(BuhoProperties.class)
public class BuhoAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(BuhoAutoConfiguration.class);

    public BuhoAutoConfiguration(BuhoProperties properties, Environment environment) {
        log.debug("Properties: {}", properties);
        boolean escritura = environment.getProperty("buho.escritura.habilitada", Boolean.class, false);
        boolean exigirToken = environment.getProperty("buho.seguridad.exigir-token", Boolean.class, false);
        if (escritura && !exigirToken) {
            log.warn("[Buho] endpoints de escritura expuestos sin token: buho.escritura.habilitada=true y "
                    + "buho.seguridad.exigir-token=false");
        }
    }

    @Bean
    @ConditionalOnMissingBean
    public BuhoApi busquedaController(BuhoService busquedaService) {
        log.info("Iniciando controlador de busquedas");
        return new BuhoApi(busquedaService);
    }

    @Bean
    @ConditionalOnMissingBean
    public BuhoService busquedaService(BuhoProperties properties, BuhoPersistable repository) {
        log.info("Iniciando servicio de busquedas");
        return new BuhoService(properties, repository);
    }

    @Bean
    @ConditionalOnMissingBean
    public BuhoPersistable persistableRepository(BuhoProperties properties, BuhoCache buhoCache) {
        log.info("Iniciando repositorio de persistencia de busquedas");
        return new BuhoPersistableImpl<>(buhoCache, properties);
    }

    @Bean
    @ConditionalOnMissingBean
    public BuhoCache buhoCache(BuhoProperties properties) {
        return new BuhoCache(properties);
    }

    /** Valores de lote y orden de Hibernate que la aplicación no haya fijado. */
    @Bean
    @ConditionalOnProperty(prefix = "buho.hibernate", name = "ajustes", matchIfMissing = true)
    public HibernatePropertiesCustomizer hibernatePerfProperties() {
        return (Map<String, Object> props) -> {
            props.putIfAbsent("hibernate.jdbc.batch_size", "50");
            props.putIfAbsent("hibernate.order_inserts", "true");
            props.putIfAbsent("hibernate.order_updates", "true");
            props.putIfAbsent("hibernate.generate_statistics", "false");
            props.putIfAbsent("hibernate.default_batch_fetch_size", "50");
            props.putIfAbsent("hibernate.query.in_clause_parameter_padding", "true");
        };
    }
}
