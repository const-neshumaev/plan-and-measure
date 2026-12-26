# SCA и зависимости

Документ фиксирует политику проверки сторонних компонентов и результат последней проверки.
Сборка и стек описаны в `README.md`, архитектурные границы — в `docs/architecture.md`, локальный
план подготовки к релизу — в `docs/work/first-release.md`.

## Политика

SCA (Software Composition Analysis, анализ состава ПО) проверяет сторонние компоненты и сверяет их
с базами известных уязвимостей. Она не заменяет анализ собственного кода, фаззинг и проверку на
устройстве и не доказывает отсутствие уязвимостей.

- **Обязательная область проверки:**
  1. Фактически разрешённый `releaseRuntimeClasspath`, включая транзитивные зависимости, — то,
     что попадает в APK/AAB.
  2. Инструменты сборки: Gradle wrapper, AGP, Kotlin и buildscript classpath.
  3. Тестовые зависимости отдельно: они в APK не попадают.
- **Инструмент:** OSV-Scanner CLI без постоянного Gradle-плагина по CycloneDX SBOM разрешённых
  конфигураций и живой базе OSV.dev. Инструменты сборки дополнительно сверяются с публичными
  рекомендациями Gradle. Лицензии проверяются по тем же координатам через API deps.dev и POM.
- **Периодичность:** перед каждым публичным выпуском; не реже раза в квартал; внепланово при
  сообщении об уязвимости в используемой библиотеке или инструменте.
- **Реакция на находку:** проверить затронутую версию, попадание в APK и практический вектор
  атаки. Исправлять только подтверждённые практически значимые проблемы. Обновление одной
  зависимости или инструмента — отдельное изменение с `testDebugUnitTest`, `assembleDebug`,
  `assembleRelease`, `bundleRelease`, `lintRelease` и проверкой на устройстве, если поведение
  могло измениться.
- **Уязвимости инструментов сборки**, не попадающие в APK, оцениваются по риску сборочной среды.
  Если исправления нет в поддерживаемой версии, риск явно принимается до следующего планового
  обновления инструмента.
- **Автоматизация:** workflow `.github/workflows/ci.yml` запускает `Build and test` и `SCA` на
  каждом PR и push в `main`. Job `SCA` строит SBOM скриптом `tools/sca/generate-sboms.gradle` и
  проверяет runtime, compile, unit-test и buildscript с Gradle wrapper через OSV-Scanner.
  Принятые риски buildscript перечислены в `tools/sca/osv-scanner-buildscript.toml` с датой
  пересмотра. Для устойчивости к разовым сетевым сбоям Gradle-шаги и вызовы OSV-Scanner
  повторяются один раз через `tools/ci/retry.sh`, а скачивание OSV-Scanner идёт с `curl --retry`.
  Dependabot alerts и security updates включены в настройках репозитория; version updates для
  Gradle отключены (`open-pull-requests-limit: 0`), чтобы major-обновления Android и Compose
  проверялись отдельным решением. GitHub Actions обновляются еженедельно одной группой, лимит —
  2 открытых PR.

## Проверка от 2026-12-26

- **Дата и время:** 2026-12-26, 13:49 UTC (16:49 Europe/Minsk).
- **Инструмент:** OSV-Scanner 2.8.1 (`osv-scalibr` 0.5.4, commit `1ee9155`), живая база OSV.dev
  (фиксированной версии базы нет; состояние зафиксировано датой и временем запроса).
- **Среда:** JDK 19 (Temurin 19.0.2), Gradle 9.9.4, AGP 9.5.3, Kotlin 2.5.0, `compileSdk` и
  `targetSdk` 36, `minSdk` 24.
- **Область и результат:**

| Область | Пакетов | Уязвимостей |
|---|---:|---:|
| `releaseRuntimeClasspath` (APK/AAB, с транзитивными) | 57 | 0 |
| `releaseCompileClasspath` | 44 | 0 |
| `unitTestRuntimeClasspath` (логический граф, включая runtime, JUnit и Hamcrest) | 88 | 0 |
| buildscript classpath (AGP, Kotlin, плагины и Gradle 9.9.4) | 110 | 8 в 6 пакетах, все приняты |

Прямые зависимости приложения не менялись: `androidx.core:core-ktx` 1.13.1,
`androidx.lifecycle:*` 2.8.7, `androidx.activity:activity-compose` 1.9.3, Compose BOM 2024.06.00
(Compose 1.6.8, Material3 1.2.1), `kotlinx-serialization-json` 1.7.3,
`androidx.exifinterface:exifinterface` 1.3.7; тестовая — `junit:junit` 4.13.2.

### Исправлено: Gradle 9.6.0 → 9.9.4

Gradle wrapper проверен по GitHub Security Advisories проекта `gradle/gradle` и через OSV по
координате `org.gradle:gradle-core` (в OSV те же рекомендации имеют ID `GRADLE-2026-*`). Версия
9.6.0 была затронута 12 рекомендациями (2 critical, 10 high): code injection в Kotlin DSL plugin
accessors (`GHSA-586q-8676-p43g`) и version catalog accessors (`GHSA-3cfg-jpcr-gfp3`), fallback
на следующий репозиторий при ошибке TLS
(`GHSA-j5m7-59rp-24f5`), небезопасная десериализация в daemon (`GHSA-xwqc-3h47-hg64`,
`GHSA-mvvg-497x-hmj8`), доверие project-supplied и stale daemon registry
(`GHSA-gqrr-4j89-5267`, `GHSA-pcp8-98xm-c6pr`), race при создании daemon registry
(`GHSA-35pj-rg5r-8rpv`), непроверка SFTP host keys (`GHSA-4mf6-7pm2-6wm8`), пропуск проверки
transitive snapshot (`GHSA-7f7r-77ff-fr6f`), предсказуемый каталог TestKit
(`GHSA-99wf-vhq9-wm2x`) и regex-фильтр `includeModule` (`GHSA-882j-w269-vr32`).

Все они исправлены в актуальной стабильной версии 9.9.4. Wrapper обновлён вместе с ним;
SHA-256 дистрибутива и wrapper jar закреплены и сверены с `services.gradle.org`. После
обновления прошли `testDebugUnitTest`, `assembleDebug`, `assembleRelease`, `bundleRelease` и
`lintRelease` (0 ошибок, 43 предупреждения).

### Исправлено: Kotlin 2.2.10 → 2.5.0

Kotlin Gradle Plugin 2.2.10 был затронут `GHSA-r937-wjx7-w2jp` (CVE-2026-53914, moderate):
небезопасная десериализация в метаданных build cache позволяет выполнить код. По базе OSV
уязвимость исправлена в 2.4.20-Beta1. Kotlin обновлён до 2.5.0 — последней стабильной версии на
дату проверки; плагины Compose и serialization обновлены вместе с ним. KGP 2.5.0 подключён в
buildscript classpath выравниванием версий Gradle: AGP 9.5.3 поставляет KGP 2.2.10 как
минимальную версию встроенной поддержки Kotlin и принимает объявленный KGP 2.2.10 или новее.

Запись `GHSA-r937-wjx7-w2jp` удалена из `tools/sca/osv-scanner-buildscript.toml`. После
обновления прошли `testDebugUnitTest`, `assembleDebug`, `assembleRelease`, `bundleRelease` и
`lintRelease` (0 ошибок, 41 предупреждение). Debug-сборка установлена на Xiaomi 11T, `MainActivity`
объявлен resumed и работает без падений в `logcat` (устройство было заблокировано, поэтому
установка, запуск Activity и отсутствие падений проверены без ручного обхода экранов).
Комбинация Kotlin 2.5.0 с Gradle 9.9.4 и AGP 9.5.3 выходит за официально полностью
поддерживаемый диапазон Kotlin (Gradle 8.14–9.8.1, AGP 8.8.2–9.4.1): на дату проверки AGP 9.6,
который переходит на KGP 2.5.0 по умолчанию, ещё не стабилен. Возврат к поддерживаемой
комбинации добавлен в `docs/roadmap.md`.

### Принятые риски в buildscript classpath

Эти пакеты не попадают в APK, не обрабатывают недоверенный ввод при обычной сборке и приходят
транзитивно через AGP 9.5.3 (последнюю стабильную на дату проверки). Риск принят до следующего
планового обновления AGP:

| Пакет | Версия | Advisories | Решение |
|---|---|---|---|
| `org.bouncycastle:bcpkix-jdk18on` | 1.80.2 | `GHSA-wg6q-6289-32hp` (moderate) | Используется AGP/`apksig` для наших подписей и сертификатов, а не внешнего ASN.1; обновить с AGP |
| `org.bouncycastle:bcprov-jdk18on` | 1.80.2 | `GHSA-9pwp-9qqc-pr26` (critical), `GHSA-cggx-vw4r-j93f`, `GHSA-qp49-qgx5-5m26` (high) | То же: только сборочный класс AGP, внешние ASN.1/сертификаты не обрабатываются |
| `org.apache.commons:commons-lang3` | 3.16.0 | `GHSA-j288-q9x7-2f5v` (moderate) | Рекурсия в `ClassUtils` на длинных именах классов; в сборке нет недоверенного ввода |
| `com.google.guava:guava` | 33.4.0-jre | `GHSA-xxph-c9ww-hj94` (high) | OOM при Java-десериализации недоверенных данных; в сборке такой десериализации нет |
| `org.jdom:jdom2` | 2.0.6 | `GHSA-2363-cqg2-863c` (high) | XXE в `SAXBuilder`; разбираются только контролируемые нами XML проекта |
| `org.bitbucket.b_c:jose4j` | 0.9.5 | `GHSA-3677-xxcr-wjqv` (high) | DoS через сжатый JWE; внешние JWE в сборке не обрабатываются |

Эти 8 ID перечислены в `tools/sca/osv-scanner-buildscript.toml` с `effectiveUntil = 2027-03-31`.
После этой даты SCA снова начнёт падать до пересмотра рисков или обновления AGP.

### Лицензии

- Все 57 runtime-пакетов — Apache-2.0 (по API deps.dev).
- Test-only: JUnit 4.13.2 — EPL-1.0, Hamcrest Core 1.3 — New BSD (BSD-3-Clause); в APK не входят.
- Buildscript-зависимости не распространяются в APK и отдельно по лицензиям не разбирались.

Лицензии совместимы с публикацией, но Apache-2.0 требует предоставлять пользователям текст
лицензии и уведомления сторонних компонентов. В приложении отдельного раздела лицензий пока нет;
решение вынесено в этап 7F.

## Воспроизведение

1. Собрать CycloneDX 1.5 SBOM из разрешённых конфигураций Gradle:

   ```text
   ./gradlew -I tools/sca/generate-sboms.gradle :app:generateScaSboms -PscaOutDir=build/sca/sbom
   ```

2. Проверить runtime, compile и unit-test зависимости:

   ```text
   osv-scanner scan source \
     -L build/sca/sbom/releaseRuntimeClasspath.cdx.json \
     -L build/sca/sbom/releaseCompileClasspath.cdx.json \
     -L build/sca/sbom/unitTestRuntimeClasspath.cdx.json
   ```

3. Проверить buildscript и Gradle wrapper с принятыми рисками:

   ```text
   osv-scanner scan source \
     --config tools/sca/osv-scanner-buildscript.toml \
     -L build/sca/sbom/buildscriptClasspath.cdx.json
   ```

4. Для лицензий запросить
   `https://api.deps.dev/v3alpha/systems/maven/packages/<group:name>/versions/<version>` по каждому
   пакету.

Те же шаги выполняет job `SCA` в `.github/workflows/ci.yml`. Версия OSV-Scanner 2.8.1 и SHA-256
Linux-бинарника закреплены в workflow.
