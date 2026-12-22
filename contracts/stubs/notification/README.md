# Notification Service WireMock Stubs

Contract-aligned WireMock mappings for `notification-service` (`contracts/openapi/notification.yaml`),
for use by `web-ui` or integration tests when running against mocked notification APIs.

## Usage
```bash
docker run --rm -p 8084:8080 -v "$PWD/contracts/stubs/notification/wiremock:/home/wiremock/mappings" wiremock/wiremock:3.9.2
```
