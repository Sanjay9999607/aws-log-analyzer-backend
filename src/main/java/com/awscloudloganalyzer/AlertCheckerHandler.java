package com.awscloudloganalyzer;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.GetItemResponse;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;
import software.amazon.awssdk.services.sns.SnsClient;
import software.amazon.awssdk.services.sns.model.PublishRequest;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/**
 * Invoked as a Task step inside the Step Functions alert workflow.
 * Input (from Step Functions) is a Map with: fileId, filename, errorCount, criticalCount.
 */
public class AlertCheckerHandler implements RequestHandler<Map<String, Object>, Map<String, Object>> {

    private static final Region AWS_REGION = Region.AP_SOUTH_1;

    private final DynamoDbClient dynamoDbClient = DynamoDbClient.builder().region(AWS_REGION).build();
    private final SnsClient snsClient = SnsClient.builder().region(AWS_REGION).build();

    private static final String DEDUPE_TABLE_NAME = System.getenv("ALERT_DEDUPE_TABLE_NAME");
    private static final String SNS_TOPIC_ARN = System.getenv("ALERT_TOPIC_ARN");
    private static final long DEDUPE_WINDOW_MINUTES = 10;

    @Override
    public Map<String, Object> handleRequest(Map<String, Object> input, Context context) {
        String filename = String.valueOf(input.get("filename"));
        String fileId = String.valueOf(input.get("fileId"));
        int errorCount = ((Number) input.getOrDefault("errorCount", 0)).intValue();
        int criticalCount = ((Number) input.getOrDefault("criticalCount", 0)).intValue();

        // Use filename as the dedupe key, so repeated uploads with the same name
        // within the cooldown window don't spam alerts
        boolean alreadyAlerted = wasRecentlyAlerted(filename);

        Map<String, Object> result = new HashMap<>();
        result.put("fileId", fileId);
        result.put("filename", filename);

        if (alreadyAlerted) {
            result.put("alertSent", false);
            result.put("reason", "Recently alerted, skipping duplicate");
            return result;
        }

        sendAlertEmail(filename, errorCount, criticalCount);
        recordAlertSent(filename);

        result.put("alertSent", true);
        return result;
    }

    private boolean wasRecentlyAlerted(String filename) {
        if (DEDUPE_TABLE_NAME == null || DEDUPE_TABLE_NAME.isEmpty()) return false;

        Map<String, AttributeValue> key = new HashMap<>();
        key.put("service_key", AttributeValue.builder().s(filename).build());

        GetItemResponse response = dynamoDbClient.getItem(
                GetItemRequest.builder().tableName(DEDUPE_TABLE_NAME).key(key).build());

        if (!response.hasItem()) return false;

        String lastAlertTimeStr = response.item().get("last_alert_time").s();
        Instant lastAlertTime = Instant.parse(lastAlertTimeStr);
        Instant cutoff = Instant.now().minusSeconds(DEDUPE_WINDOW_MINUTES * 60);

        return lastAlertTime.isAfter(cutoff);
    }

    private void recordAlertSent(String filename) {
        if (DEDUPE_TABLE_NAME == null || DEDUPE_TABLE_NAME.isEmpty()) return;

        Map<String, AttributeValue> item = new HashMap<>();
        item.put("service_key", AttributeValue.builder().s(filename).build());
        item.put("last_alert_time", AttributeValue.builder().s(Instant.now().toString()).build());

        dynamoDbClient.putItem(PutItemRequest.builder().tableName(DEDUPE_TABLE_NAME).item(item).build());
    }

    private void sendAlertEmail(String filename, int errorCount, int criticalCount) {
        if (SNS_TOPIC_ARN == null || SNS_TOPIC_ARN.isEmpty()) return;

        String message = String.format(
                "ALERT: %s contained %d ERROR and %d CRITICAL log entries. Please review.",
                filename, errorCount, criticalCount
        );

        snsClient.publish(PublishRequest.builder()
                .topicArn(SNS_TOPIC_ARN)
                .subject("Log Analyzer Alert: " + filename)
                .message(message)
                .build());
    }
}