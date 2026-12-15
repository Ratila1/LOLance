# WireMock stubs for exchange REST contract

Файлы здесь — обычные JSON mapping-файлы для любой WireMock-клиента
(структура `request` / `response`, как у WireMock standalone/mapping JSON).

Запуск (пример, без инфраструктуры WireMock в проекте):

```bash
java -jar wiremock-standalone.jar --root-dir <каталог-этого-папки> --port 8081
```

Любой WireMock-клиент (JUnit WireMock, MockWebServer не подходит — это не WireMock)
может загрузить эти файлы из папки.

Формат mapping:
- `request`: `method`, `url` или `urlPattern` (`{var}` — path-параметр),
  необязательные `headers`.
- `response`: `status`, `contentType`, `body` (JSON-объект/массив/строка),
  `headers` (значения строкой).

Пути и ответы соответствуют `contracts/openapi/exchange.yaml` и fixtures.
