package org.angbyte.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.angbyte.repositories.BuhoPersistable;
import org.angbyte.repositories.BuhoPersistableImpl;
import org.angbyte.resources.BuhoApi;
import org.angbyte.seguridad.SeguridadTokenProperties;
import org.angbyte.service.BuhoService;
import org.angbyte.utils.BuhoCache;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration;
import org.springframework.boot.autoconfigure.orm.jpa.HibernatePropertiesCustomizer;
import org.springframework.boot.autoconfigure.transaction.TransactionAutoConfiguration;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.validation.annotation.Validated;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Arranque de {@link BuhoAutoConfiguration} en una app web: con y sin JPA, beans propios y ajustes de Hibernate. */
@ExtendWith(OutputCaptureExtension.class)
class BuhoAutoConfigurationTest {

    private static final AutoConfigurations JPA = AutoConfigurations.of(DataSourceAutoConfiguration.class,
            HibernateJpaAutoConfiguration.class, TransactionAutoConfiguration.class, BuhoAutoConfiguration.class);

    private final WebApplicationContextRunner conJpa = new WebApplicationContextRunner()
            .withConfiguration(JPA)
            .withPropertyValues("spring.datasource.url=jdbc:h2:mem:buho-autoconf;DB_CLOSE_DELAY=-1",
                    "spring.jpa.hibernate.ddl-auto=none");

    @Test
    void conJpaRegistraLosBeansDeBuho() {
        conJpa.run(ctx -> {
            assertThat(ctx).hasNotFailed();
            assertThat(ctx).hasSingleBean(BuhoApi.class).hasSingleBean(BuhoService.class)
                    .hasSingleBean(BuhoPersistable.class).hasSingleBean(BuhoCache.class)
                    .hasSingleBean(HibernatePropertiesCustomizer.class);
        });
    }

    @Test
    void sinDataSourceNoRompeElArranqueNiRegistraBuho() {
        new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(BuhoAutoConfiguration.class))
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    assertThat(ctx).doesNotHaveBean(BuhoApi.class).doesNotHaveBean(BuhoPersistable.class);
                });
    }

    /**
     * hibernate-validator es opcional. Boot valida toda clase {@code @Validated} en cuanto ve la API
     * jakarta.validation, y sin proveedor la app no arranca (NoProviderFoundException).
     */
    @Test
    void propiedadesNoExigenProveedorDeValidacion() {
        assertThat(BuhoProperties.class.isAnnotationPresent(Validated.class)).isFalse();
        assertThat(SeguridadTokenProperties.class.isAnnotationPresent(Validated.class)).isFalse();
    }

    @Test
    void pathSinBarraSeNormalizaSinHibernateValidator() {
        conJpa.withClassLoader(new FilteredClassLoader("org.hibernate.validator"))
                .withPropertyValues("buho.path=busquedas")
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed().hasSingleBean(BuhoApi.class);
                    assertThat(ctx.getBean(BuhoProperties.class).getPath()).isEqualTo("/busquedas");
                });
    }

    @Test
    void ajustesDeHibernateActivosPorOmisionYApagables() {
        conJpa.run(ctx -> {
            Map<String, Object> props = new HashMap<>();
            props.put("hibernate.jdbc.batch_size", "20");
            ctx.getBean(HibernatePropertiesCustomizer.class).customize(props);
            assertThat(props).containsEntry("hibernate.jdbc.batch_size", "20")
                    .containsEntry("hibernate.order_inserts", "true")
                    .containsEntry("hibernate.default_batch_fetch_size", "50")
                    .containsEntry("hibernate.query.in_clause_parameter_padding", "true");
        });
        conJpa.withPropertyValues("buho.hibernate.ajustes=false")
                .run(ctx -> assertThat(ctx).hasNotFailed().doesNotHaveBean(HibernatePropertiesCustomizer.class));
    }

    @Test
    void beansPropiosReemplazanALosDeBuho() {
        conJpa.withUserConfiguration(RepositorioPropio.class).run(ctx -> {
            assertThat(ctx).hasNotFailed();
            assertThat(ctx).hasSingleBean(BuhoPersistable.class).hasSingleBean(BuhoPersistableImpl.class);
            assertThat(ctx.getBean(BuhoPersistable.class)).isInstanceOf(RepositorioPropio.Subclase.class);
            assertThat(ctx).hasSingleBean(BuhoService.class);
        });
        conJpa.withUserConfiguration(CachePropia.class).run(ctx ->
                assertThat(ctx).hasSingleBean(BuhoCache.class).getBean(BuhoCache.class).isSameAs(CachePropia.CACHE));
    }

    @Test
    void noRegistraNingunJacksonDeLaApp() {
        conJpa.run(ctx -> assertThat(ctx).hasNotFailed()
                .doesNotHaveBean(Jackson2ObjectMapperBuilder.class).doesNotHaveBean(ObjectMapper.class));
        conJpa.withUserConfiguration(MapperPropio.class).run(ctx ->
                assertThat(ctx).hasSingleBean(ObjectMapper.class).getBean(ObjectMapper.class).isSameAs(MapperPropio.MAPPER));
    }

    @Test
    void avisaEscrituraSinToken(CapturedOutput salida) {
        conJpa.withPropertyValues("buho.escritura.habilitada=true").run(ctx -> assertThat(ctx).hasNotFailed());
        assertThat(salida).contains("endpoints de escritura expuestos sin token");
    }

    @Test
    void sinAvisoDeEscrituraConTokenOSinEscritura(CapturedOutput salida) {
        conJpa.run(ctx -> assertThat(ctx).hasNotFailed());
        conJpa.withPropertyValues("buho.escritura.habilitada=true", "buho.seguridad.exigir-token=true")
                .run(ctx -> assertThat(ctx).hasNotFailed());
        assertThat(salida).doesNotContain("endpoints de escritura expuestos sin token");
    }

    @Configuration(proxyBeanMethods = false)
    static class RepositorioPropio {
        static class Subclase extends BuhoPersistableImpl<Object> {
            Subclase(BuhoCache cache, BuhoProperties props) {
                super(cache, props);
            }
        }

        @Bean
        Subclase miRepositorio(BuhoCache cache, BuhoProperties props) {
            return new Subclase(cache, props);
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class CachePropia {
        static final BuhoCache CACHE = new BuhoCache(new BuhoProperties());

        @Bean
        BuhoCache miCache() {
            return CACHE;
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class MapperPropio {
        static final ObjectMapper MAPPER = new ObjectMapper();

        @Bean
        ObjectMapper miMapper() {
            return MAPPER;
        }
    }
}
