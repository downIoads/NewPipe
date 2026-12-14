plugins {
    id("com.android.library")
}

android {
    namespace = "org.schabi.newpipe.fasttranslation"
    compileSdk = 36

    defaultConfig {
        // Marian uses bionic's glob and iconv. NewPipe gates loading this library on API 28.
        minSdk = 28
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild {
            cmake {
                targets += "newpipe-bergamot"
                arguments += listOf("-DCMAKE_BUILD_TYPE=Release", "-DANDROID_STL=c++_static", "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
}
