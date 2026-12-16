# MultiRoblox — Diagnóstico e Integração com Pasta Segura Samsung (Knox)

Este projeto mantém o nome **MultiRoblox**, interface cinza-escura minimalista, botão vermelho `+`, leitura de aplicativos instalados no dispositivo, identificação explícita de perfis, persistência local das entradas cadastradas e cópia local de staging (APK base + splits) — **sem simular instâncias isoladas inexistentes**.

## 1. Pasta Segura Samsung (Knox) no Galaxy Tab A9+ (6 GB RAM, Android 16)

- **Configuração manual:** A Pasta Segura é administrada pelo sistema Samsung; APIs públicas não permitem que o MultiRoblox crie, instale, abra ou controle aplicativos dentro dela nem acesse dados privados de outro perfil.
- **Staging local:** Copiar o APK base e os splits para o armazenamento privado do MultiRoblox serve apenas para inspeção/staging local; não cria uma instância executável nem altera arquivos originais.
- **Execução simultânea:** Manter duas sessões 3D ativas simultaneamente em 6 GB de RAM depende do sistema, da memória livre e do aplicativo, exigindo teste real no tablet.

## 2. Compilação via GitHub Actions

O workflow `.github/workflows/android-build.yml` configura **JDK 17**, **Android SDK** e **Gradle 8.11.1**, gera o wrapper oficial com `gradle wrapper --gradle-version 8.11.1 --distribution-type bin` caso `gradle/wrapper/gradle-wrapper.jar` não esteja presente, executa `./gradlew assembleDebug` e envia `app/build/outputs/apk/debug/app-debug.apk` como artefato (`MultiRoblox-debug-apk`).
