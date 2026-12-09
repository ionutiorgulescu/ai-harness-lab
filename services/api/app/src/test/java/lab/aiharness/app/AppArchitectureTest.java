package lab.aiharness.app;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_USE_FIELD_INJECTION;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_USE_JAVA_UTIL_LOGGING;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** House rules for the Spring application, checked on its compiled classes. */
class AppArchitectureTest {

    private static final JavaClasses APP = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("lab.aiharness.app");

    @Test
    void dependencies_come_in_through_constructors() {
        // Like NestJS constructor injection: no @Autowired fields, so every dependency is visible
        // in the constructor and a class can be built in a test without Spring.
        NO_CLASSES_SHOULD_USE_FIELD_INJECTION.check(APP);
    }

    @Test
    void configuration_is_immutable_and_validated() {
        classes()
                .that()
                .areAnnotatedWith(ConfigurationProperties.class)
                .should()
                .beAssignableTo(Record.class)
                .andShould()
                .beAnnotatedWith(Validated.class)
                .because("settings are read once and checked at start-up (fail fast)")
                .check(APP);
    }

    @Test
    void output_goes_through_the_logger() {
        // System.out/err would bypass the JSON log format; java.util.logging bypasses Logback.
        NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS.check(APP);
        NO_CLASSES_SHOULD_USE_JAVA_UTIL_LOGGING.check(APP);
    }
}
