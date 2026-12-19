package io.kluev.watchlist.infra.nflow;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.RestController;

import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class NflowRestApiExposureTest {

    @Test
    void nflowRestControllersAndBeansAreOnClasspath() {
        ClassPathScanningCandidateComponentProvider scanner =
                new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        scanner.addIncludeFilter(new AnnotationTypeFilter(Component.class));

        Set<String> scanned = scanner.findCandidateComponents("io.nflow.rest.v1.springweb").stream()
                .map(BeanDefinition::getBeanClassName)
                .collect(Collectors.toSet());

        assertThat(scanned).contains(
                "io.nflow.rest.v1.springweb.WorkflowDefinitionResource",
                "io.nflow.rest.v1.springweb.WorkflowInstanceResource",
                "io.nflow.rest.v1.springweb.MaintenanceResource",
                "io.nflow.rest.v1.springweb.StatisticsResource",
                "io.nflow.rest.v1.springweb.WorkflowExecutorResource");
    }

    @Test
    void mainApplicationRegistersNflowRestComponentScan() throws Exception {
        // WatchListApplication declares @ComponentScan("io.nflow.rest"), so Spring registers the
        // nflow REST @RestController/@Component beans on startup.
        Class<?> mainClass = Class.forName("io.kluev.watchlist.WatchListApplication");
        ComponentScan scan = mainClass.getAnnotation(ComponentScan.class);
        assertThat(scan).withFailMessage("@ComponentScan on WatchListApplication must include io.nflow.rest").isNotNull();
        assertThat(scan.value()).contains("io.nflow.rest");
    }
}