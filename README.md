# LocalCart Backend

Spring Boot API for the LocalCart marketplace (`/api/v1`).

## Structure

```
backend/
├── src/main/java/com/localcart/   # Application code
├── src/main/resources/            # Config + Flyway migrations
├── src/test/                      # Tests
├── monitoring/                    # Prometheus/Grafana configs (docker-compose)
├── Dockerfile                     # Production image (JAR)
├── pom.xml
└── mvnw / mvnw.cmd
```

## Local development

From repo root:

```powershell
docker compose up -d postgres redis
cd backend
.\mvnw.cmd spring-boot:run
```

API: `http://127.0.0.1:8080/api/v1`  
Health: `http://127.0.0.1:8080/actuator/health`

## Environment variables

Copy from repo root `.env.example`. Key variables:

| Variable | Purpose |
|----------|---------|
| `SPRING_PROFILES_ACTIVE` | `dev` or `prod` |
| `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USER`, `DB_PASSWORD` | PostgreSQL (dev) |
| `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD` | PostgreSQL (prod) |
| `JWT_SECRET` | Auth tokens |
| `APP_CORS_ALLOWED_ORIGINS` | Frontend URL(s), comma-separated |
| `RAZORPAY_KEY_ID`, `RAZORPAY_KEY_SECRET` | Payments (test/live) |
| `PAYMENT_RAZORPAY_ENABLED`, `PAYMENT_DEFAULT_GATEWAY` | Gateway selection |

## Deploy (standalone backend repo)

This folder is self-contained. Push **only `backend/`** to a separate GitHub repo for Render/Railway:

1. Set **Root Directory** to `.` (repo root is the backend)
2. **Dockerfile** path: `Dockerfile`
3. Port: `8080`
4. Set env vars from `.env.example`

Webhook URL: `https://YOUR-API-HOST/api/v1/payments/webhook`

See [../docs/DEPLOYMENT_GITHUB_STUDENT_PACK.md](../docs/DEPLOYMENT_GITHUB_STUDENT_PACK.md).

## Build JAR

```bash
./mvnw clean package -DskipTests
java -jar target/localcart-*.jar
```
