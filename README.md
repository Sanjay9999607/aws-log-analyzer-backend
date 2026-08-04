# AWS Cloud Log Analyzer

A fully serverless log ingestion, classification, and alerting platform built with Spring Boot, React, and native AWS services. It parses log data into severity levels, stores and indexes it, visualizes trends on a dashboard, and automatically emails alerts when error thresholds are crossed — with zero servers to manage and zero idle cost.

![Architecture](architecture-diagram.svg)

---

## 📖 Overview

AWS Cloud Log Analyzer simplifies observability for any application's logs by combining:

- log ingestion from uploaded files or manual text input,
- severity-based classification (INFO, WARNING, ERROR, CRITICAL, BUG),
- automatic structured storage and historical indexing,
- dashboard-based visualization with charts,
- and automated, deduplicated email alerting.

It is built entirely as Infrastructure as Code (AWS SAM) and deploys in one command, making it suitable for demos, portfolio projects, and as a foundation for real observability tooling.

---

## ✨ Key Features

- 📤 Log ingestion from uploaded `.log`/`.txt` files **or** manual pasted text
- 🏷️ Severity-based parsing for INFO, WARNING, ERROR, CRITICAL, and BUG logs
- 📊 Dashboard with summary badges, pie chart, line chart, search, and level filters
- 🚨 Automatic alert generation for CRITICAL/ERROR events, with cooldown-based deduplication
- 📜 Full history view — every processed file stored and revisitable
- ☁️ 100% AWS-native, serverless storage and compute (no local/mock mode — everything runs on real AWS)
- 🌓 Dark-themed, responsive dashboard UI
- 🔁 One-command deployment via AWS SAM

---

## 🏗️ Architecture

```
User Browser
    │
    ▼
React Frontend (Vercel)
    │
    ▼
API Gateway
    │
    ▼
Lambda — ParserFunction (Spring Boot)
    │
    ├── Amazon S3            (raw + parsed log storage)
    ├── Amazon DynamoDB       (file summary / history)
    ├── Amazon SQS            (decoupled audit event queue + DLQ)
    └── AWS Step Functions    (alert workflow)
              │
              ▼
      Lambda — AlertCheckerFunction
              │
              ├── Amazon DynamoDB   (alert dedupe check)
              └── Amazon SNS        (email alert)
```

See the diagram above for the full visual layout. Note: for simplicity the diagram shows one DynamoDB icon, but there are two separate tables in practice — one for file history, one for alert-dedupe tracking.

---

## 🛠️ Tech Stack

**Backend**
- Java 17
- Spring Boot 3
- AWS Lambda (via `aws-serverless-java-container`)
- AWS SDK v2 (S3, DynamoDB, SQS, SNS, Step Functions clients)

**Frontend**
- React 18 (Vite)
- Recharts (pie chart + line chart)

**Infrastructure & Deployment**
- AWS SAM (Infrastructure as Code)
- AWS CLI
- Amazon API Gateway
- Amazon S3
- Amazon DynamoDB
- Amazon SQS
- Amazon SNS
- AWS Step Functions
- AWS IAM (least-privilege, auto-generated per function)
- Vercel (frontend hosting)

---

## 📁 Repository Structure

**Backend** — `aws-log-analyzer-backend`
```
aws-cloud-log-analyzer/
├── src/main/java/com/awscloudloganalyzer/
│   ├── AwsCloudLogAnalyzerApplication.java   # Spring Boot entry point
│   ├── StreamLambdaHandler.java              # Bridges API Gateway <-> Spring Boot
│   ├── ParserController.java                 # POST /process
│   ├── QueryController.java                  # GET /history, GET /results/{fileId}
│   ├── AlertCheckerHandler.java               # Step Functions task: dedupe + SNS publish
│   └── CorsConfig.java                        # Browser CORS support
├── statemachine/
│   └── alert_workflow.asl.json                # Step Functions state machine definition
├── template.yaml                              # Full SAM infrastructure definition
└── pom.xml
```

**Frontend** — `aws-log-analyzer-frontend`
```
log-analyzer-frontend/
├── src/
│   └── App.jsx     # Upload / Results / History views
├── index.html
└── package.json
```

---

## 🚀 Getting Started

### Prerequisites

Make sure the following are installed:
- Java 17+
- Maven
- Node.js 18+
- AWS CLI + AWS SAM CLI, configured with an AWS account
- Docker Desktop (used by SAM for local Lambda builds/testing)

### 1. Clone both repositories
```bash
git clone https://github.com/Sanjay9999607/aws-log-analyzer-backend.git
git clone https://github.com/Sanjay9999607/aws-log-analyzer-frontend.git
```

### 2. Run the backend locally
```bash
cd aws-log-analyzer-backend
mvn clean package
sam build
sam local start-api
```
The backend will run at:
```
http://localhost:3000
```

### 3. Run the frontend locally
```bash
cd aws-log-analyzer-frontend
npm install
npm run dev
```
The frontend will run at:
```
http://localhost:5173
```

---

## ☁️ AWS Deployment

Deploy the entire backend — Lambda functions, API Gateway, S3, DynamoDB, SQS, SNS, and Step Functions — in one command:

```bash
cd aws-log-analyzer-backend
sam deploy --guided
```

You'll be prompted for a stack name, AWS region, and an email address for alerts. After deployment, check that email inbox and confirm the SNS subscription — this is required before alert emails will actually arrive.

### AWS services used
- **AWS Lambda** — log parsing and alert checking
- **Amazon API Gateway** — REST API layer
- **Amazon S3** — raw and structured log storage
- **Amazon DynamoDB** — file history and alert dedupe tracking
- **Amazon SQS** — decoupled audit event queue with dead-letter queue
- **Amazon SNS** — email alert delivery
- **AWS Step Functions** — alert workflow orchestration
- **AWS IAM** — least-privilege roles per function

---

## 📡 API Overview

| Method | Endpoint | Description |
|---|---|---|
| `POST` | `/process` | Accepts `{ logText, filename }`, returns classified counts + parsed lines |
| `GET` | `/history` | Returns every previously processed file with summary counts |
| `GET` | `/results/{fileId}` | Returns full detail for one specific file |

### Example
```bash
curl -X POST https://xwiyn10c3k.execute-api.ap-south-1.amazonaws.com/Prod/process \
  -H "Content-Type: application/json" \
  -d '{"logText": "2026-08-03 ERROR Payment failed"}'
```

---

## 📊 Dashboard Features

The frontend includes:
- summary badges for INFO / WARNING / ERROR / CRITICAL / BUG counts,
- a pie chart showing level distribution,
- a line chart showing count by level,
- a filterable, color-coded log line table,
- editable alert threshold inputs,
- a full history view with click-through to any past result.

---

## 🧪 Usage Examples

**Paste and process a sample log**
```
2026-08-03 09:12:01 INFO Order 8841 received
2026-08-03 09:12:08 ERROR Payment gateway timeout
2026-08-03 09:12:10 CRITICAL Database connection pool exhausted
```

**Upload a file** — use the "Upload file" tab in the dashboard to select a `.log` or `.txt` file directly.

---

## ⚙️ Configuration

| Parameter | Purpose | Set via |
|---|---|---|
| `AlertEmail` | Email address to receive alerts | `sam deploy --guided` prompt |
| `LOG_BUCKET_NAME` | S3 bucket name | Auto-set by SAM in Lambda environment |
| `SUMMARY_TABLE_NAME` | DynamoDB history table name | Auto-set by SAM in Lambda environment |
| `AUDIT_QUEUE_URL` | SQS queue URL | Auto-set by SAM in Lambda environment |
| `ALERT_STATE_MACHINE_ARN` | Step Functions ARN | Auto-set by SAM in Lambda environment |
| `ALERT_DEDUPE_TABLE_NAME` | Dedupe table name | Auto-set by SAM in Lambda environment |
| `ALERT_TOPIC_ARN` | SNS topic ARN | Auto-set by SAM in Lambda environment |

All of these are wired automatically through `template.yaml` — no manual `.env` file needed.

---

## 🔒 Security

- IAM roles scoped per-function to only the exact S3 bucket, DynamoDB table, SQS queue, and SNS topic each Lambda needs
- No hardcoded credentials anywhere in source — all AWS access is via IAM roles at runtime
- CORS explicitly configured rather than left wide open by default
- **Not yet implemented:** user authentication (API is currently open to anyone with the URL) — see Known Limitations

---

## 🐛 Troubleshooting

**"Failed to fetch" in the frontend**
Check that CORS is enabled in both `template.yaml` (`Globals: Api: Cors`) and the Spring Boot `CorsConfig` class.

**Region / credentials error on Lambda startup**
AWS SDK clients need an explicit region set — see `Region.AP_SOUTH_1` in `ParserController` and `AlertCheckerHandler` constructors.

**SNS alert email never arrives**
Confirm the subscription first — check the target inbox for "AWS Notification - Subscription Confirmation" and click the confirm link. Some email providers (notably Gmail) pre-scan links automatically and can invalidate the one-time confirmation link; if this happens, use `aws sns confirm-subscription --topic-arn <arn> --token <token>` directly via CLI instead.

**Lambda build fails with "class is public, should be declared in a file named..."**
Check the filename casing exactly matches the public class name — Java is case-sensitive about this on some filesystems.

---

## 📝 Known Limitations / Future Work

- No authentication yet — a natural next step would be AWS Cognito with an API Gateway authorizer
- SQS audit queue currently has no active consumer (reserved for future analytics)
- Alert threshold is fixed server-side; frontend threshold inputs are currently a client-side preview only
- No automated test suite beyond the default Spring Boot context-load test

---

## 📄 License

This project is intended for educational, demo, and portfolio use.

---

## 🙏 Acknowledgments

- AWS for the Free Tier that made this entire project possible at zero cost
- The open source community behind Spring Boot, React, and Recharts

---

## 👤 Author

Sanjay
