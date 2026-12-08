import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.tasks.SourceSetContainer
import org.gradle.api.tasks.testing.Test
import org.gradle.api.tasks.testing.junitplatform.JUnitPlatformOptions
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.dependencies
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.register
import org.gradle.kotlin.dsl.withType
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension

class KotlinJvmConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("org.jetbrains.kotlin.jvm")

            extensions.configure<KotlinJvmProjectExtension> {
                jvmToolchain(libs.version("java").toInt())
                compilerOptions {
                    freeCompilerArgs.addAll(
                        "-Xjsr305=strict",
                        "-Xannotation-default-target=param-property",
                        // Bean Validation needs constraints on type arguments, such as List<@ValidUuid String>.
                        "-Xemit-jvm-type-annotations",
                    )
                }
            }

            tasks.withType<Test>().configureEach {
                useJUnitPlatform()
            }

            registerTaggedTestTask(
                name = UNIT_TEST_TASK,
                description = "Runs the tests that are not tagged \"$INTEGRATION_TEST_TAG\".",
            ) { excludeTags(INTEGRATION_TEST_TAG) }
            registerTaggedTestTask(
                name = INTEGRATION_TEST_TASK,
                description = "Runs the tests tagged \"$INTEGRATION_TEST_TAG\".",
            ) { includeTags(INTEGRATION_TEST_TAG) }

            dependencies {
                "testImplementation"(libs.library("junit-jupiter"))
                "testImplementation"(libs.library("assertk"))
                "testRuntimeOnly"(libs.library("junit-platform-launcher"))
            }
        }
    }
}

private fun Project.registerTaggedTestTask(
    name: String,
    description: String,
    tags: JUnitPlatformOptions.() -> Unit,
) {
    val testSourceSet = extensions.getByType<SourceSetContainer>().getByName("test")
    tasks.register<Test>(name) {
        this.description = description
        group = "verification"
        testClassesDirs = testSourceSet.output.classesDirs
        classpath = testSourceSet.runtimeClasspath
        useJUnitPlatform(tags)
        // A module may hold only one kind of test, so its other task finds none.
        failOnNoDiscoveredTests.set(false)
    }
}

internal const val UNIT_TEST_TASK = "unitTest"
internal const val INTEGRATION_TEST_TASK = "integrationTest"
