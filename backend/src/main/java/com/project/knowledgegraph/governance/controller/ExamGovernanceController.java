package com.project.knowledgegraph.governance.controller;

import com.project.knowledgegraph.auth.CurrentUser;
import com.project.knowledgegraph.governance.service.ExamGovernanceService;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/governance")
@CrossOrigin(origins = "*")
public class ExamGovernanceController {

    private final ExamGovernanceService governanceService;
    private final CurrentUser currentUser;

    public ExamGovernanceController(ExamGovernanceService governanceService, CurrentUser currentUser) {
        this.governanceService = governanceService;
        this.currentUser = currentUser;
    }

    @GetMapping("/courses")
    public List<Map<String, Object>> listCourses() {
        return governanceService.listCourses(currentUser.id());
    }

    @GetMapping("/courses/{courseId}")
    public Map<String, Object> getCourseDetails(@PathVariable String courseId) {
        return governanceService.getCourseDetails(courseId, currentUser.id());
    }

    @PostMapping(value = "/syllabus", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> createSyllabusCourse(
            @RequestParam("courseName") String courseName,
            @RequestParam(value = "courseCode", required = false) String courseCode,
            @RequestParam(value = "syllabusText", required = false) String syllabusText,
            @RequestParam(value = "file", required = false) MultipartFile file
    ) {
        try {
            return ResponseEntity.ok(governanceService.createCourseFromSyllabus(currentUser.id(), courseName, courseCode, syllabusText, file));
        } catch (IOException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    @PostMapping(value = "/courses/{courseId}/materials", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> uploadMaterial(
            @PathVariable String courseId,
            @RequestParam(value = "section", required = false) String section,
            @RequestParam("file") MultipartFile file
    ) {
        try {
            return ResponseEntity.ok(governanceService.uploadCourseMaterial(courseId, currentUser.id(), section, file));
        } catch (IOException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    @PostMapping(value = "/courses/{courseId}/audit-exam", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> auditExam(
            @PathVariable String courseId,
            @RequestParam(value = "examText", required = false) String examText,
            @RequestParam(value = "file", required = false) MultipartFile file,
            @RequestParam(value = "minHotPct", required = false) Integer minHotPct
    ) {
        try {
            return ResponseEntity.ok(governanceService.auditQuestionPaper(courseId, currentUser.id(), examText, file, minHotPct));
        } catch (IOException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    @DeleteMapping("/courses/{courseId}")
    public ResponseEntity<Void> deleteCourse(@PathVariable String courseId) {
        governanceService.deleteCourse(courseId, currentUser.id());
        return ResponseEntity.ok().build();
    }

    @DeleteMapping("/courses/{courseId}/materials")
    public ResponseEntity<Map<String, Object>> deleteCourseMaterial(
            @PathVariable String courseId,
            @RequestParam("fileName") String fileName,
            @RequestParam(value = "section", required = false) String section) {
        return ResponseEntity.ok(governanceService.deleteCourseMaterial(courseId, currentUser.id(), fileName, section));
    }
}
