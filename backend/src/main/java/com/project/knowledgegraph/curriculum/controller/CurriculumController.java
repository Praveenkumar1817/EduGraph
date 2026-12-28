package com.project.knowledgegraph.curriculum.controller;

import com.project.knowledgegraph.curriculum.service.CurriculumIntelligenceService;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/curriculum")
@CrossOrigin(origins = "*")
public class CurriculumController {

    private final CurriculumIntelligenceService curriculumService;

    public CurriculumController(CurriculumIntelligenceService curriculumService) {
        this.curriculumService = curriculumService;
    }

    @GetMapping
    public List<Map<String, Object>> listCurricula() {
        return curriculumService.listCurricula();
    }

    @GetMapping("/{id}")
    public Map<String, Object> getCurriculum(@PathVariable String id) {
        return curriculumService.getCurriculumDetails(id);
    }

    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> importCurriculum(
            @RequestParam(value = "semesterName", required = false) String semesterName,
            @RequestParam(value = "syllabusText", required = false) String syllabusText,
            @RequestParam(value = "file", required = false) MultipartFile file) {
        try {
            return ResponseEntity.ok(curriculumService.importSemesterCurriculum(semesterName, syllabusText, file));
        } catch (IOException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteCurriculum(@PathVariable String id) {
        curriculumService.deleteCurriculum(id);
        return ResponseEntity.ok().build();
    }
}
