# Deploying OffPay

## Local
```bash
cp .env.example .env   # then edit DB_PASS
docker compose up --build
```
Simulator: http://localhost:3000. Health: http://localhost:8080/actuator/health

## Option A: Render or Railway (S3 disabled)
1. Create a managed PostgreSQL 16 database.
2. Create a service from this repo using the root `Dockerfile`.
3. Set `DB_URL` and `SPRING_DATASOURCE_URL` to `jdbc:postgresql://HOST:5432/DBNAME`
   (not the `postgres://user:pass@...` form). Set `DB_USER` / `SPRING_DATASOURCE_USERNAME`
   and `DB_PASS` / `SPRING_DATASOURCE_PASSWORD`.
4. Set `PORT=8080`, `STORAGE_S3_ENABLED=false`, health check path `/actuator/health`.

These hosts cannot attach an AWS IAM role to your container, so keep S3 off here.

## Option B: AWS EC2 with S3 audit archive
1. Create a private S3 bucket (Block Public Access on).
2. Create an IAM role for EC2 with this policy and attach it to the instance:
```json
{
  "Version": "2012-10-17",
  "Statement": [{
    "Effect": "Allow",
    "Action": ["s3:PutObject"],
    "Resource": "arn:aws:s3:::YOUR_BUCKET/*"
  }]
}
```
   Add `s3:GetObject` (and `s3:ListBucket` on the bucket ARN) only if the app reads
   archives back. A customer-managed KMS key also needs `kms:GenerateDataKey`.
3. Require IMDSv2 and allow the extra network hop that Docker adds. Without
   hop limit 2, the SDK in the container may not get the role credentials:
```bash
aws ec2 modify-instance-metadata-options --instance-id i-XXXXXXXX \
  --http-tokens required --http-put-response-hop-limit 2
```
4. Install Docker and the Compose plugin, clone the repo, create `.env` with
   `STORAGE_S3_ENABLED=true`, `STORAGE_S3_BUCKET`, `AWS_REGION`, then run
   `docker compose up -d --build`.
5. Put TLS in front (ALB, or Caddy/nginx with a certificate). Do not expose
   ports 5432 or 8080 publicly.

Do not set `AWS_ACCESS_KEY_ID` or `AWS_SECRET_ACCESS_KEY`. The AWS SDK v2 default
credentials provider picks up the instance role.

## Frontend on Vercel
1. Import the repo and set **Root Directory** to `offpay-simulator`.
2. Framework preset: Vite (build `npm run build`, output `dist`).
3. In `offpay-simulator/vercel.json`, replace `YOUR-BACKEND-HOST` with the
   backend's HTTPS host, then deploy. If the simulator does not call the backend,
   delete the `/api` rewrite.
