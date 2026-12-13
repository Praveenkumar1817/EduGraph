package com.project.knowledgegraph.resource.service;

import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class UploadJobService {

    public static class UploadJobStatus {
        public String jobId;
        public String status; // QUEUED, PROCESSING, COMPLETED, FAILED
        public String stage;
        public int processedChunks;
        public int totalChunks;
        public String resourceId;
        public String error;
    }

    private final Map<String, UploadJobStatus> jobs = new ConcurrentHashMap<>();

    public UploadJobStatus createJob(String jobId) {
        UploadJobStatus job = new UploadJobStatus();
        job.jobId = jobId;
        job.status = "QUEUED";
        job.stage = "Queued for processing...";
        job.processedChunks = 0;
        job.totalChunks = 0;
        jobs.put(jobId, job);
        return job;
    }

    public void updateProgress(String jobId, String stage, int processed, int total) {
        UploadJobStatus job = jobs.get(jobId);
        if (job != null) {
            job.status = "PROCESSING";
            job.stage = stage;
            job.processedChunks = processed;
            job.totalChunks = total;
        }
    }

    public void complete(String jobId, String resourceId) {
        UploadJobStatus job = jobs.get(jobId);
        if (job != null) {
            job.status = "COMPLETED";
            job.stage = "Completed";
            job.resourceId = resourceId;
        }
    }

    public void fail(String jobId, String error) {
        UploadJobStatus job = jobs.get(jobId);
        if (job != null) {
            job.status = "FAILED";
            job.stage = "Failed";
            job.error = error;
        }
    }

    public UploadJobStatus getJob(String jobId) {
        return jobs.get(jobId);
    }
}
