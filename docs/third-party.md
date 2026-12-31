# Third-party material in the app

The info page of the app shows these notices with the full license texts: `info/InfoApp.kt`, `res/raw/license_*.txt` (taken from the sources on 2026-12-24) and `res/raw/info_page_*.txt`. Keep both in step.

| What | Source | License |
| --- | --- | --- |
| kotpass 0.13.0, reads and writes KeePass files | https://github.com/Anvell/kotpass | MIT |
| Bouncy Castle: kotpass contains Argon2, Blake2b, ChaCha20, Salsa20 and Twofish code taken over from it | https://www.bouncycastle.org | MIT |
| Okio 3.15.0 | https://github.com/square/okio | Apache 2.0 |
| kotlinx.coroutines 1.10.2 | https://github.com/Kotlin/kotlinx.coroutines | Apache 2.0 |
| Kotlin standard library | https://github.com/JetBrains/kotlin | Apache 2.0 |
| AndroidX (with Biometric, DataStore, AppCompat, Fragment) and Jetpack Compose | https://developer.android.com/jetpack/androidx | Apache 2.0 |
| Guava ListenableFuture, JSpecify annotations (needed by AndroidX) | https://github.com/google/guava, https://github.com/jspecify/jspecify | Apache 2.0 |
| kotlinx.serialization, kotlinx.atomicfu, JetBrains Annotations (needed by the libraries above) | https://github.com/Kotlin, https://github.com/JetBrains/java-annotations | Apache 2.0 |
| Google Play services, sign-in to Google Drive (play-services-auth 22.0.0) | https://developers.google.com/android | Android Software Development Kit License |
| Protocol Buffers, part of AndroidX DataStore | https://github.com/protocolbuffers/protobuf | BSD 3-Clause |
| English word list (`words_en.txt`), "EFF Large Wordlist", dice numbers removed | https://www.eff.org/files/2016/07/18/eff_large_wordlist.txt | CC BY 4.0 according to https://www.eff.org/copyright; the list itself names no license |
| German word list (`words_de.txt`), "de-7776-v1" | https://github.com/dys2p/wordlists-de | CC0 (also offered under Unlicense and BSD-3) |
| Public Suffix List (`resources/.../public_suffixes.txt`), as shipped with OkHttp 5.5.1, comments removed, names in ASCII | https://publicsuffix.org | MPL 2.0 |

The icons in `res/drawable` are our own.
