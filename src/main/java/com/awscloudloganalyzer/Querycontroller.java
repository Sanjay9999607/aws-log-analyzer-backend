package com.awscloudloganalyzer;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.*;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;

import java.io.ByteArrayOutputStream;
import java.util.*;

@RestController
public class Querycontroller {

    private static final Region AWS_REGION = Region.AP_SOUTH_1;

    private final DynamoDbClient dynamoDbClient = DynamoDbClient.builder().region(AWS_REGION).build();
    private final S3Client s3Client = S3Client.builder().region(AWS_REGION).build();

    @Value("${LOG_BUCKET_NAME:}")
    private String bucketName;

    @Value("${SUMMARY_TABLE_NAME:}")
    private String tableName;

    // GET /history -> list of all past uploaded files with their summary counts
    @GetMapping("/history")
    public Map<String, Object> getHistory() {
        List<Map<String, Object>> files = new ArrayList<>();

        ScanRequest scanRequest = ScanRequest.builder().tableName(tableName).build();
        ScanResponse scanResponse = dynamoDbClient.scan(scanRequest);

        for (Map<String, AttributeValue> item : scanResponse.items()) {
            Map<String, Object> file = new HashMap<>();
            file.put("fileId", getString(item, "file_id"));
            file.put("filename", getString(item, "filename"));
            file.put("uploadedAt", getString(item, "uploaded_at"));
            file.put("totalLines", getNumber(item, "total_lines"));
            file.put("infoCount", getNumber(item, "info_count"));
            file.put("warningCount", getNumber(item, "warning_count"));
            file.put("errorCount", getNumber(item, "error_count"));
            file.put("criticalCount", getNumber(item, "critical_count"));
            file.put("bugCount", getNumber(item, "bug_count"));
            files.add(file);
        }

        // Most recent first
        files.sort((a, b) -> String.valueOf(b.get("uploadedAt")).compareTo(String.valueOf(a.get("uploadedAt"))));

        Map<String, Object> response = new HashMap<>();
        response.put("files", files);
        response.put("count", files.size());
        return response;
    }

    // GET /results/{fileId} -> full parsed line-by-line detail for one file, pulled from S3 + summary from DynamoDB
    @GetMapping("/results/{fileId}")
    public Map<String, Object> getResults(@PathVariable String fileId) {
        Map<String, Object> response = new HashMap<>();

        // 1. Fetch summary from DynamoDB
        Map<String, AttributeValue> key = new HashMap<>();
        key.put("file_id", AttributeValue.builder().s(fileId).build());
        GetItemResponse itemResponse = dynamoDbClient.getItem(
                GetItemRequest.builder().tableName(tableName).key(key).build());

        if (!itemResponse.hasItem()) {
            response.put("error", "File not found");
            return response;
        }

        Map<String, AttributeValue> item = itemResponse.item();
        response.put("fileId", fileId);
        response.put("filename", getString(item, "filename"));
        response.put("uploadedAt", getString(item, "uploaded_at"));
        response.put("totalLines", getNumber(item, "total_lines"));
        response.put("infoCount", getNumber(item, "info_count"));
        response.put("warningCount", getNumber(item, "warning_count"));
        response.put("errorCount", getNumber(item, "error_count"));
        response.put("criticalCount", getNumber(item, "critical_count"));
        response.put("bugCount", getNumber(item, "bug_count"));

        // 2. Fetch the detailed parsed lines from S3
        try {
            String parsedJson = fetchFromS3(fileId + "/parsed.json");
            response.put("parsedLinesJson", parsedJson);
        } catch (Exception e) {
            response.put("parsedLinesJson", "[]");
        }

        return response;
    }

    private String fetchFromS3(String key) throws Exception {
        ResponseInputStream<GetObjectResponse> s3Object = s3Client.getObject(
                GetObjectRequest.builder().bucket(bucketName).key(key).build());
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        s3Object.transferTo(buffer);
        return buffer.toString("UTF-8");
    }

    private String getString(Map<String, AttributeValue> item, String key) {
        AttributeValue value = item.get(key);
        return value != null ? value.s() : "";
    }

    private int getNumber(Map<String, AttributeValue> item, String key) {
        AttributeValue value = item.get(key);
        return value != null ? Integer.parseInt(value.n()) : 0;
    }
}