package org.angbyte.config;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.deser.DeserializationProblemHandler;
import jakarta.annotation.PostConstruct;
import org.springframework.stereotype.Component;

@Component
public class JacksonDebugConfig {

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
                System.err.println("Propiedad problemática: " + propertyName + " en " + beanOrClass.getClass().getName());
                return true;
            }
        });
    }
}