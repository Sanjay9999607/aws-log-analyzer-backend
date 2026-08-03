package com.awscloudloganalyzer;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.sfn.SfnClient;
import software.amazon.awssdk.services.sfn.model.StartExecutionRequest;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;

@RestController
public class ParserController {

    private static final Region AWS_REGION = Region.AP_SOUTH_1;

    private final S3Client s3Client = S3Client.builder().region(AWS_REGION).build();
    private final DynamoDbClient dynamoDbClient = DynamoDbClient.builder().region(AWS_REGION).build();
    private final SqsClient sqsClient = SqsClient.builder().region(AWS_REGION).build();
    private final SfnClient sfnClient = SfnClient.builder().region(AWS_REGION).build();

    @Value("${LOG_BUCKET_NAME:}")
    private String bucketName;

    @Value("${SUMMARY_TABLE_NAME:}")
    private String tableName;

    @Value("${AUDIT_QUEUE_URL:}")
    private String queueUrl;

    @Value("${ALERT_STATE_MACHINE_ARN:}")
    private String stateMachineArn;

    @PostMapping("/process")
    public Map<String, Object> processLog(@RequestBody Map<String, String> request) {
        String rawText = request.get("logText");
        String filename = request.getOrDefault("filename", "manual-entry-" + Instant.now().toEpochMilli() + ".log");
        String fileId = UUID.randomUUID().toString();

        int infoCount = 0, warningCount = 0, errorCount = 0, criticalCount = 0, bugCount = 0;
        List<Map<String, String>> parsedLines = new ArrayList<>();

        for (String line : rawText.split("\n")) {
            if (line.trim().isEmpty()) continue;

            String level;
            if (line.contains("CRITICAL")) {
                level = "CRITICAL";
                criticalCount++;
            } else if (line.contains("BUG")) {
                level = "BUG";
                bugCount++;
            } else if (line.contains("ERROR")) {
                level = "ERROR";
                errorCount++;
            } else if (line.contains("WARNING")) {
                level = "WARNING";
                warningCount++;
            } else {
                level = "INFO";
                infoCount++;
            }

            Map<String, String> entry = new HashMap<>();
            entry.put("line", line);
            entry.put("level", level);
            parsedLines.add(entry);
        }

        // 1. Save raw log text to S3
        saveToS3(fileId + "/raw.log", rawText);

        // 2. Save parsed/structured JSON to S3
        String parsedJson = buildParsedJson(parsedLines);
        saveToS3(fileId + "/parsed.json", parsedJson);

        // 3. Save summary record to DynamoDB (used later by History page)
        saveSummaryToDynamoDb(fileId, filename, parsedLines.size(),
                infoCount, warningCount, errorCount, criticalCount, bugCount);

        // 4. Send an audit event to SQS (decoupled, non-blocking record of this processing event)
        sendAuditEvent(fileId, filename, errorCount, criticalCount);

        // 5. Kick off the Step Functions alert-check workflow (fire-and-forget, does not block the response)
        startAlertWorkflow(fileId, filename, errorCount, criticalCount);

        Map<String, Object> response = new HashMap<>();
        response.put("fileId", fileId);
        response.put("filename", filename);
        response.put("totalLines", parsedLines.size());
        response.put("infoCount", infoCount);
        response.put("warningCount", warningCount);
        response.put("errorCount", errorCount);
        response.put("criticalCount", criticalCount);
        response.put("bugCount", bugCount);
        response.put("parsedLines", parsedLines);

        return response;
    }

    private void saveToS3(String key, String content) {
        if (bucketName == null || bucketName.isEmpty()) return; // allows local testing without S3 configured
        s3Client.putObject(
                PutObjectRequest.builder().bucket(bucketName).key(key).build(),
                software.amazon.awssdk.core.sync.RequestBody.fromString(content, StandardCharsets.UTF_8)
        );
    }

    private void saveSummaryToDynamoDb(String fileId, String filename, int totalLines,
                                        int info, int warning, int error, int critical, int bug) {
        if (tableName == null || tableName.isEmpty()) return;

        Map<String, AttributeValue> item = new HashMap<>();
        item.put("file_id", AttributeValue.builder().s(fileId).build());
        item.put("filename", AttributeValue.builder().s(filename).build());
        item.put("uploaded_at", AttributeValue.builder().s(Instant.now().toString()).build());
        item.put("total_lines", AttributeValue.builder().n(String.valueOf(totalLines)).build());
        item.put("info_count", AttributeValue.builder().n(String.valueOf(info)).build());
        item.put("warning_count", AttributeValue.builder().n(String.valueOf(warning)).build());
        item.put("error_count", AttributeValue.builder().n(String.valueOf(error)).build());
        item.put("critical_count", AttributeValue.builder().n(String.valueOf(critical)).build());
        item.put("bug_count", AttributeValue.builder().n(String.valueOf(bug)).build());

        dynamoDbClient.putItem(PutItemRequest.builder().tableName(tableName).item(item).build());
    }

    private void sendAuditEvent(String fileId, String filename, int errorCount, int criticalCount) {
        if (queueUrl == null || queueUrl.isEmpty()) return;

        String messageBody = String.format(
                "{\"fileId\":\"%s\",\"filename\":\"%s\",\"errorCount\":%d,\"criticalCount\":%d}",
                fileId, filename, errorCount, criticalCount
        );
        sqsClient.sendMessage(SendMessageRequest.builder().queueUrl(queueUrl).messageBody(messageBody).build());
    }

    private void startAlertWorkflow(String fileId, String filename, int errorCount, int criticalCount) {
        if (stateMachineArn == null || stateMachineArn.isEmpty()) return;

        String input = String.format(
                "{\"fileId\":\"%s\",\"filename\":\"%s\",\"errorCount\":%d,\"criticalCount\":%d}",
                fileId, filename, errorCount, criticalCount
        );
        sfnClient.startExecution(StartExecutionRequest.builder()
                .stateMachineArn(stateMachineArn)
                .input(input)
                .build());
    }

    private String buildParsedJson(List<Map<String, String>> parsedLines) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < parsedLines.size(); i++) {
            Map<String, String> entry = parsedLines.get(i);
            sb.append("{\"level\":\"").append(entry.get("level")).append("\",\"line\":\"")
                    .append(entry.get("line").replace("\"", "\\\"")).append("\"}");
            if (i < parsedLines.size() - 1) sb.append(",");
        }
        sb.append("]");
        return sb.toString();
    }
}