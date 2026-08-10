package org.cadenzaflow.bpm.extension.entra;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.library.GeneralCodingRules;

/**
 * Architecture-discipline tests (pattern donor: dnms-store). Baseline coding rules plus
 * containment rules that keep implementation choices swappable.
 */
@AnalyzeClasses(
    packages = "org.cadenzaflow.bpm.extension.entra",
    importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTests {

  // ---------------------------------------------------------------------------
  // General coding rules
  // ---------------------------------------------------------------------------

  @ArchTest
  static final ArchRule noClasses_shouldAccessStandardStreams =
      GeneralCodingRules.NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS;

  @ArchTest
  static final ArchRule noClasses_shouldThrowGenericExceptions =
      GeneralCodingRules.NO_CLASSES_SHOULD_THROW_GENERIC_EXCEPTIONS;

  @ArchTest
  static final ArchRule noClasses_shouldUseFieldInjection =
      GeneralCodingRules.NO_CLASSES_SHOULD_USE_FIELD_INJECTION;

  // ---------------------------------------------------------------------------
  // Containment rules - implementation choices stay swappable
  // ---------------------------------------------------------------------------

  /** Caffeine is an implementation detail of the cache package (QueryCache facade). */
  @ArchTest
  static final ArchRule caffeineTypes_stayInside_cache =
      noClasses()
          .that().resideOutsideOfPackage("..entra.cache..")
          .should().dependOnClassesThat()
          .resideInAnyPackage("com.github.benmanes.caffeine..");

  /** Token acquisition/transport details stay behind the graph package. */
  @ArchTest
  static final ArchRule httpClientTypes_stayInside_graph =
      noClasses()
          .that().resideOutsideOfPackage("..entra.graph..")
          .should().dependOnClassesThat()
          .resideInAnyPackage("org.apache.hc..");

  /** Micrometer is optional; only the metrics package may touch it (no-op elsewhere). */
  @ArchTest
  static final ArchRule micrometerTypes_stayInside_metrics =
      noClasses()
          .that().resideOutsideOfPackage("..entra.metrics..")
          .should().dependOnClassesThat()
          .resideInAnyPackage("io.micrometer..");
}
