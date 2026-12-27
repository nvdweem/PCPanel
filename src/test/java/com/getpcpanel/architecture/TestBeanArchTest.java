package com.getpcpanel.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;

import java.lang.annotation.Inherited;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Vetoed;

/**
 * Scopes are {@link Inherited}, so a fake that extends a service is a bean too. Quarkus finds the beans among the test
 * classes when it starts a {@code @QuarkusIntegrationTest}, which then fails on two beans of one type. Only the native
 * build runs those tests; this rule tells every build.
 */
@AnalyzeClasses(packages = "com.getpcpanel", importOptions = ImportOption.OnlyIncludeTests.class)
class TestBeanArchTest {
    @ArchTest
    static final ArchRule fakesOfServicesAreNoBeans = classes()
            .that(new DescribedPredicate<>("are beans through the service they extend") {
                @Override
                public boolean test(JavaClass type) {
                    return !type.getModifiers().contains(JavaModifier.ABSTRACT)
                            && !type.isInnerClass() && !type.isAnonymousClass() && !type.isLocalClass()
                            && type.getAllRawSuperclasses().stream().anyMatch(parent -> parent.isAnnotatedWith(ApplicationScoped.class));
                }
            })
            .should().beAnnotatedWith(Vetoed.class);
}
