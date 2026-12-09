package lab.aiharness.core;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

/**
 * Core stays framework-free (ADR 0012): its compiled code may use only the JDK, JSpecify's
 * null annotations and core itself. The build rule in core/build.gradle.kts keeps Spring off
 * the classpath; this test also catches any other library (Jackson, Jakarta, ...).
 */
class CoreArchitectureTest {

    private static final JavaClasses CORE = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("lab.aiharness.core");

    @Test
    void core_depends_only_on_the_jdk_and_itself() {
        classes()
                .should()
                .onlyDependOnClassesThat()
                .resideInAnyPackage("java..", "org.jspecify.annotations..", "lab.aiharness.core..")
                .because("core is plain Java; frameworks and libraries belong in app (ADR 0012)")
                .check(CORE);
    }
}
