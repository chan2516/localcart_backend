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

## Deploy to EC2

This folder can be pushed as a standalone backend repository. The workflow at
`.github/workflows/deploy-ec2.yml` deploys every push to `main`.

Prepare the EC2 server once:

1. Clone this repository at `/opt/localcart/localcart_backend`.
2. Create `/opt/localcart/localcart_backend/backend.env` with the production variables.
3. Create the Docker network `localcart-network`.
4. Create the `localcart-postgres` and `localcart-redis` containers on that network.
5. Create Docker volumes `localcart-uploads` and `localcart-logs`.

Use `.env.example` as the starting point, but keep the completed `backend.env`
only on EC2. Set `APP_CORS_ALLOWED_ORIGINS` to the exact Amplify origin and set
`LOCAL_PUBLIC_BASE_URL` to the final HTTPS API domain.

Configure these GitHub repository secrets:

| Secret | Value |
| --- | --- |
| `EC2_HOST` | EC2 public DNS name or Elastic IP |
| `EC2_USER` | `ubuntu` |
| `EC2_SSH_KEY` | Contents of the EC2 private key |
| `EC2_FINGERPRINT` | SSH host fingerprint, recommended |

The deployment builds a commit-tagged image, keeps the previous container until
the health check passes, and rolls back if `/actuator/health` does not become
available. Keep `backend.env` only on the server; never commit it.

Webhook URL: `https://YOUR-API-HOST/api/v1/payments/webhook`

### Verify the API from your desktop

For a temporary connectivity test, allow inbound TCP `8080` in the EC2 security
group from your desktop IP only, then run:

```powershell
curl.exe -i http://ec2-3-110-194-36.ap-south-1.compute.amazonaws.com:8080/actuator/health
```

Expected response:

```text
HTTP/1.1 200
{"status":"UP"}
```

This HTTP URL is only a connectivity test. An HTTPS Amplify site should use a
final HTTPS API domain behind an AWS load balancer. After that is configured,
set `NEXT_PUBLIC_API_URL` in Amplify to
`https://YOUR-API-DOMAIN/api/v1` and redeploy the frontend.

## Build JAR

```bash
./mvnw clean package -DskipTests
java -jar target/localcart-*.jar
```
