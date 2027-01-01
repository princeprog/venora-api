package com.venora.api;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;

/**
 * Module boundaries. Each module (identity, business, access, ...) has web, application and domain packages. Other
 * modules may use only its application services and the value types they return.
 */
@AnalyzeClasses(packages = "com.venora.api", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTests {

	@ArchTest
	static final ArchRule controllersAreEntryPointsOnly = noClasses().that()
		.resideOutsideOfPackage("com.venora.api..web..")
		.should()
		.dependOnClassesThat()
		.resideInAPackage("com.venora.api..web..");

	@ArchTest
	static final ArchRule domainStaysIndependentOfServices = noClasses().that()
		.resideInAPackage("com.venora.api..domain..")
		.should()
		.dependOnClassesThat()
		.resideInAnyPackage("com.venora.api..application..", "com.venora.api..web..");

	@ArchTest
	static final ArchRule domainIsPrivateToItsModule = classes().that()
		.resideInAPackage("com.venora.api.(*).domain..")
		.should(onlyBeUsedInsideTheirModule());

	private static ArchCondition<JavaClass> onlyBeUsedInsideTheirModule() {
		return new ArchCondition<>("only be used inside their own module") {
			@Override
			public void check(JavaClass target, ConditionEvents events) {
				String module = module(target);
				target.getDirectDependenciesToSelf().forEach(dependency -> {
					JavaClass origin = dependency.getOriginClass();
					String from = module(origin);
					if (from != null && !from.equals(module)) {
						events.add(SimpleConditionEvent.violated(dependency, dependency.getDescription()));
					}
				});
			}
		};
	}

	private static String module(JavaClass javaClass) {
		String name = javaClass.getPackageName();
		String prefix = "com.venora.api.";
		if (!name.startsWith(prefix)) {
			return null;
		}
		String rest = name.substring(prefix.length());
		int dot = rest.indexOf('.');
		String module = dot < 0 ? rest : rest.substring(0, dot);
		return module.equals("shared") || module.equals("config") || dot < 0 ? null : module;
	}

}
