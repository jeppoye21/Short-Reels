subprojects {
    apply(plugin = "com.android.library")
    apply(plugin = "kotlin-android")
    apply(plugin = "com.lagradost.cloudstream3.gradle")

    cloudstream {
        setRepo("jeppowe21", "Short-Reels", "builds", "repo.json")
    }

    extensions.configure<LibraryExtension> {
        namespace = "com.example.shortreels"
        compileSdk = 34

        defaultConfig {
            minSdk = 21
        }

        compileOptions {
            sourceCompatibility = JavaVersion.VERSION_17
            targetCompatibility = JavaVersion.VERSION_17
        }
    }

    tasks.withType<KotlinCompile>().configureEach {
        kotlinOptions {
            jvmTarget = "17"
        }
    }

    afterEvaluate {
        dependencies {
            add("compileOnly", "com.github.recloudstream:cloudstream:pre-release")
        }
    }
}
