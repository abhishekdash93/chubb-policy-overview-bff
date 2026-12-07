package com.chubb.apac.policy;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/** Dependencies point inward: api → service → domain ← infrastructure (CLAUDE.md, D2). */
@AnalyzeClasses(packages = "com.chubb.apac.policy", importOptions = ImportOption.DoNotIncludeTests.class)
class LayeredArchitectureTest {

    @ArchTest
    static final ArchRule should_keepDomainPlainJava = classes()
            .that().resideInAPackage("..policy.domain..")
            .should().onlyDependOnClassesThat().resideInAnyPackage("java..", "..policy.domain..")
            .because("the domain must not depend on Spring, JPA, Jackson, Kafka or the generated API");

    @ArchTest
    static final ArchRule should_keepServiceFreeOfInfrastructureAndApi = noClasses()
            .that().resideInAPackage("..policy.service..")
            .should().dependOnClassesThat().resideInAnyPackage("..policy.infrastructure..", "..policy.api..")
            .because("services use domain ports only");

    @ArchTest
    static final ArchRule should_keepApiFreeOfInfrastructure = noClasses()
            .that().resideInAPackage("..policy.api..")
            .should().dependOnClassesThat().resideInAPackage("..policy.infrastructure..")
            .because("controllers reach data only through services");

    @ArchTest
    static final ArchRule should_haveNoCyclesBetweenPackages = slices()
            .matching("com.chubb.apac.policy.(**)")
            .should().beFreeOfCycles();
}
