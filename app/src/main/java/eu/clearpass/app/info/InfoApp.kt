package eu.clearpass.app.info

import eu.clearpass.app.R

/** What the shared info page (InfoScreen.kt) shows about this app. */
val ThisApp = InfoApp(
    name = "clearpass",
    icon = R.drawable.ic_launcher_foreground,
    websiteLanguages = setOf(
        "en", "ar", "de", "es", "fr", "hi", "id", "it", "nl", "pl", "pt-br", "ru", "sl", "tr", "uk", "zh-hans", "zh-hant",
    ),
    // From `gradlew :app:dependencies --configuration releaseRuntimeClasspath`, details in docs/third-party.md.
    libraries = listOf(
        InfoLibrary("kotpass", InfoLicense("MIT License (kotpass)", R.raw.license_kotpass)),
        InfoLibrary(
            "Bouncy Castle (Argon2, Blake2b, ChaCha20, Salsa20, Twofish in kotpass)",
            InfoLicense("MIT License (Bouncy Castle)", R.raw.license_bouncy_castle),
        ),
        InfoLibrary("Jetpack Compose, Material 3", Apache2),
        InfoLibrary(
            "AndroidX Activity, Annotation, AppCompat, Arch Core, Autofill, Biometric, Collection, Concurrent, Core, " +
                "CursorAdapter, CustomView, DataStore, DrawerLayout, Emoji2, Fragment, Graphics, Interpolator, Lifecycle, " +
                "Loader, NavigationEvent, ProfileInstaller, SavedState, Startup, Tracing, VectorDrawable, VersionedParcelable, " +
                "ViewPager, Window",
            Apache2,
        ),
        InfoLibrary("Kotlin Standard Library", Apache2),
        InfoLibrary("kotlinx.atomicfu, kotlinx.coroutines, kotlinx.serialization", Apache2),
        InfoLibrary("JetBrains Annotations", Apache2),
        InfoLibrary("Guava ListenableFuture", Apache2),
        InfoLibrary("JSpecify", Apache2),
        InfoLibrary("Okio", Apache2),
        InfoLibrary("Google Play services (sign-in to Google Drive)", InfoLicense("Android Software Development Kit License", null)),
        InfoLibrary("Protocol Buffers (AndroidX DataStore)", Protobuf),
        // The license asks for the author, the source and what was changed.
        InfoLibrary(
            "English words: EFF Large Wordlist by the Electronic Frontier Foundation, dice numbers removed " +
                "(eff.org/files/2016/07/18/eff_large_wordlist.txt)",
            InfoLicense("Creative Commons Attribution 4.0 International", R.raw.license_cc_by_4_0),
        ),
        InfoLibrary(
            "German words: de-7776-v1 by dys2p (github.com/dys2p/wordlists-de)",
            InfoLicense("Creative Commons CC0 1.0 Universal", R.raw.license_cc0_1_0),
        ),
        InfoLibrary(
            "Public Suffix List by Mozilla, comments removed, names in ASCII (publicsuffix.org)",
            InfoLicense("Mozilla Public License 2.0", R.raw.license_mpl_2_0),
        ),
    ),
)
