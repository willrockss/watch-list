# План миграции на Spring Boot 4.2.0

## Текущее состояние

| Параметр | Значение |
|---|---|
| Текущая версия | **Spring Boot 4.0.9** |
| Целевая версия | **Spring Boot 4.2.0** (последняя GA) |
| Java | 21 |
| OpenRewrite | `rewrite-spring:6.37.1`, активный рецепт `UpgradeSpringBoot_4_0` |

## Что уже сделано (проект готов к 4.0+)

- ✅ `spring-boot-starter-webmvc` (новое название, не `web`)
- ✅ `spring-boot-starter-restclient` (новое название)
- ✅ Jackson 3 (`tools.jackson.*`)
- ✅ `RestClient` повсеместно вместо `RestTemplate`
- ✅ Jakarta EE (никаких `javax.*` импортов)
- ✅ Virtual threads
- ✅ OpenRewrite рецепт для 4.0 уже настроен

---

## Маршрут миграции

```
4.0.9  →  4.0.10  →  4.1.x  →  4.2.0
(patch)  (patch)   (minor)   (minor)
```

---

## Фаза 1 — Патч 4.0.9 → 4.0.10

**Риск:** минимальный

### Шаги

1. Обновить версию в `build.gradle`:
   ```gradle
   id 'org.springframework.boot' version '4.0.10'
   ```
2. Обновить явную зависимость:
   ```gradle
   implementation "org.springframework.boot:spring-boot-starter-restclient:4.0.10"
   ```
3. Запустить `./gradlew build`
4. Запустить `./gradlew integrationTest`

### Что проверяем
- Сборка проходит
- Все тесты зелёные

---

## Фаза 2 — Минор 4.0.10 → 4.1.x (через OpenRewrite)

**Риск:** средний

### Что делает OpenRewrite

Актуальный рецепт для 4.1:
```
org.openrewrite.java.spring.boot4.UpgradeSpringBoot_4_1
```

### Шаги

1. **Бэкап текущей ветки:**
   ```bash
   git checkout -b migration/spring-boot-41
   ```

2. **Обновить build.gradle:**
   ```gradle
   id 'org.springframework.boot' version '4.1.3'  // latest 4.1.x
   
   rewrite {
       activeRecipe("org.openrewrite.java.spring.boot4.UpgradeSpringBoot_4_1")
       ...
   }
   ```

3. **Запустить OpenRewrite:**
   ```bash
   ./gradlew rewriteRun
   ```
   Это автоматически:
   - Обновит зависимости через BOM
   - Применит breaking changes recipes
   - Исправит deprecated API

4. **Ревизия изменений:**
   ```bash
   git diff --stat
   git diff
   ```
   Посмотреть, что изменил OpenRewrite.

5. **Скомпилировать и протестировать:**
   ```bash
   ./gradlew build
   ./gradlew integrationTest
   ```

6. **Ручные правки (если останутся):**
   - Посмотреть warnings компилятора (`-Xlint:deprecation`)
   - Проверить changelog 4.1.x

### Потенциальные breaking changes в 4.1 (предварительно)
- Обновление транзитивных зависимостей (Netty, Tomcat, Hibernate)
- Изменения в auto-configuration
- Deprecated API, удалённый в 4.1
- Изменения в actuator endpoints

### Что проверить
- `./gradlew dependencies` — нет конфликтов версий
- Логирование при старте — нет warning'ов о deprecated
- Actuator endpoints работают

---

## Фаза 3 — Минор 4.1.3 → 4.2.0

**Риск:** средний-высокий

### Шаги

1. **Бэкап:**
   ```bash
   git checkout -b migration/spring-boot-42
   ```

2. **Обновить build.gradle:**
   ```gradle
   id 'org.springframework.boot' version '4.2.0'
   
   rewrite {
       activeRecipe("org.openrewrite.java.spring.boot4.UpgradeSpringBoot_4_2")
       setExportDatatables(false)
   }
   ```

3. **Запустить OpenRewrite:**
   ```bash
   ./gradlew rewriteRun
   ```

4. **Ревизия и тесты:**
   ```bash
   git diff
   ./gradlew build
   ./gradlew integrationTest
   ```

5. **Ручные правки** при необходимости.

---

## Фаза 4 — Чистка и оптимизация

**После успешной миграции на 4.2.0**

### 4.1 Удалить RestTemplate

В `MainBeansConfig.java`:
```java
/**
 * Will be removed in the future. Use {@link RestClient} only
 */
@Deprecated
@Bean
public RestTemplate restTemplate() { ... }
```

Можно полностью удалить этот bean — нигде в production-коде RestTemplate не используется (только в одном тесте `PlayHandlerRestClientIntegrationTest`).

### 4.2 Проверить JAXB

```gradle
runtimeOnly "javax.xml.bind:jaxb-api:2.3.1"
```
В Spring Boot 4.x / Java 21 JAXB может быть не нужен. Проверить, используется ли XML-маршаллинг через JAXB (проект использует `tools.jackson.dataformat:jackson-dataformat-xml` — это Jackson XML, не JAXB). Если JAXB не используется — удалить.

### 4.3 Обновить testcontainers

```gradle
testImplementation('org.testcontainers:testcontainers-postgresql:2.0.5')
testImplementation('org.testcontainers:testcontainers-junit-jupiter:2.0.5')
```
Проверить актуальную версию testcontainers для Spring Boot 4.2.

### 4.4 Обновить temporal SDK

```gradle
implementation('io.temporal:temporal-spring-boot-starter:1.38.0')
```
Проверить совместимость с Spring Boot 4.2.

### 4.5 Обновить restate SDK

```gradle
def restateVersion = "2.6.0"
```
Проверить совместимость с Spring Boot 4.2.

### 4.6 Обновить VK SDK

```gradle
implementation("com.vk.api:sdk:1.0.16")
```
Проверить совместимость.

### 4.7 Telegram Bots SDK

```gradle
implementation('org.telegram:telegrambots-springboot-longpolling-starter:7.3.0')
```
Проверить совместимость.

### 4.8 Micrometer metrics autoconfigure

```java
import org.springframework.boot.micrometer.metrics.autoconfigure.MeterRegistryCustomizer;
```
Проверить, не изменился ли пакет в 4.2.

---

## Фаза 5 — Финальная проверка

1. ```bash
   ./gradlew clean build integrationTest
   ```
2. ```bash
   ./gradlew dependencyInsight --dependency spring-boot
   ```
3. Docker build:
   ```bash
   ./gradlew bootBuildImage
   ```
4. Проверить actuator endpoints в-running приложении
5. Smoke-тестирование всех интеграций (Telegram, VK, Google Sheets, Jackett/JacRed/Prowlarr, qBittorrent, Temporal, Restate)

---

## Сводная таблица рисков

| Зависимость | Риск | Комментарий |
|---|---|---|
| Temporal SDK | Средний | Внешняя зависимость, может не поддерживать SB 4.2 |
| Restate SDK | Средний | Внешняя зависимость |
| VK SDK | Низкий | Простой HTTP-клиент |
| Telegram Bots | Низкий | Простой HTTP-клиент |
| Testcontainers | Низкий | Не зависит от SB |
| httpclient5 | Низкий | Независимая библиотека |
| OkHttp | Низкий | Независимая библиотека |
| Google Sheets API | Низкий | Независимый клиент |
| Lombok | Низкий | Поддерживает Java 21 |
| Jackson XML | Низкий | Уже на Jackson 3 |

---

## Итого

```
Фаза 1 (4.0.9 → 4.0.10):  ~15 мин, риск минимальный
Фаза 2 (4.0 → 4.1):       ~1-2 часа, риск средний
Фаза 3 (4.1 → 4.2):       ~1-2 часа, риск средний-высокий
Фаза 4 (чистка):           ~30 мин
Фаза 5 (финальная проверка): ~1 час

Общее время: 4-6 часов
```

Рекомендую делать поэтапно с коммитами после каждой фазы — так проще откатиться при проблемах.
