package org.angbyte.config;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.boot.autoconfigure.AutoConfigurationImportEvent;
import org.springframework.boot.autoconfigure.AutoConfigurationImportListener;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;

@Component
public class AutoConfigurationDiagnostic implements AutoConfigurationImportListener {

    private static final Logger log = LogManager.getLogger(AutoConfigurationDiagnostic.class);

    @Override
    public void onAutoConfigurationImportEvent(AutoConfigurationImportEvent event) {
        List<String> candidates = event.getCandidateConfigurations();

        Set<String> exclusions = event.getExclusions();

        log.debug("Evento de autoconfiguración. Candidatas: {}. Exclusiones: {}", candidates, exclusions);
    }
}
