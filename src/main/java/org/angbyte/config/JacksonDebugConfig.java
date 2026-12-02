package org.angbyte.config;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.deser.DeserializationProblemHandler;
import jakarta.annotation.PostConstruct;
import org.springframework.stereotype.Component;

import java.util.logging.Level;
import java.util.logging.Logger;

@Component
public class JacksonDebugConfig {

    private static final Logger LOG = Logger.getLogger(JacksonDebugConfig.class.getName());

    @PostConstruct
    public void debugJackson() {
        ObjectMapper mapper = new ObjectMapper();
        mapper.setSerializationInclusion(JsonInclude.Include.NON_NULL);

        // Agregar un listener para errores de serialización
        mapper.addHandler(new DeserializationProblemHandler() {
            @Override
            public boolean handleUnknownProperty(DeserializationContext ctxt,
                                                 JsonParser p,
                                                 JsonDeserializer<?> deserializer,
                                                 Object beanOrClass,
                                                 String propertyName) {
                LOG.log(Level.WARNING, "Propiedad problemática: " + propertyName + " en " + beanOrClass.getClass().getName());
                return true;
            }
        });
    }
}