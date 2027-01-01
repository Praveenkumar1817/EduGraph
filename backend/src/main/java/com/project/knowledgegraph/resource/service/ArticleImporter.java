package com.project.knowledgegraph.resource.service;

import com.project.knowledgegraph.chunk.domain.Chunk;
import com.project.knowledgegraph.chunk.repository.ChunkRepository;
import com.project.knowledgegraph.chunk.service.ChunkTagger;
import com.project.knowledgegraph.common.DependencyException;
import com.project.knowledgegraph.concept.service.PrerequisiteLinker;
import com.project.knowledgegraph.resource.domain.Resource;
import com.project.knowledgegraph.resource.domain.ResourceType;
import com.project.knowledgegraph.resource.repository.ResourceRepository;
import com.project.knowledgegraph.section.domain.Section;
import com.project.knowledgegraph.section.repository.SectionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Adds an article that was looked up on the web to the library, for all students. Its passages are linked to the
 * concept it was looked up for. A concept that is new waits for a review by the faculty like every other suggestion.
 */
@Service
public class ArticleImporter {

    /** Marks resources and concepts that come from looking up what a role needs */
    public static final String ORIGIN = "ROLE_RESEARCH";
    private static final int MIN_WORDS = 12;

    private static final Logger log = LoggerFactory.getLogger(ArticleImporter.class);

    private final ResourceRepository resources;
    private final SectionRepository sections;
    private final ChunkRepository chunks;
    private final ChunkTagger tagger;
    private final PrerequisiteLinker prerequisites;
    private final AiServiceClient ai;
    private final Neo4jClient neo4jClient;

    public ArticleImporter(ResourceRepository resources, SectionRepository sections, ChunkRepository chunks, ChunkTagger tagger, PrerequisiteLinker prerequisites,
                           AiServiceClient ai, Neo4jClient neo4jClient) {
        this.resources = resources;
        this.sections = sections;
        this.chunks = chunks;
        this.tagger = tagger;
        this.prerequisites = prerequisites;
        this.ai = ai;
        this.neo4jClient = neo4jClient;
    }

    /** @param concept what the article was looked up for */
    public record Article(String title, String url, String description, String source, String licence, String text, String concept) {}

    /** @return the id of the resource, which is the one that is there already if somebody else needed the article before */
    public String add(Article article) {
        List<Double> embedding = ai.generateEmbedding(article.concept());
        if (embedding == null || embedding.isEmpty()) throw unavailable();
        String known = neo4jClient.query("MATCH (r:Resource {url: $url, origin: $origin}) RETURN r.id AS id LIMIT 1")
                .bind(article.url()).to("url").bind(ORIGIN).to("origin").fetchAs(String.class).one().orElse(null);
        String id = known != null ? known : store(article);
        link(id, article.concept(), embedding);
        return id;
    }

    private String store(Article article) {
        List<String> passages = ai.semanticChunk(article.text());
        if (passages == null) throw unavailable();
        passages = passages.stream().map(String::trim).filter(p -> p.split("\\s+").length >= MIN_WORDS).toList();
        List<List<Double>> embeddings = passages.isEmpty() ? List.of() : ai.generateBatchEmbeddings(passages);
        if (passages.isEmpty() || embeddings == null || embeddings.size() != passages.size()) throw unavailable();

        Resource resource = new Resource();
        resource.setId("res-" + UUID.randomUUID().toString().substring(0, 8));
        resource.setTitle(article.title());
        // The licence asks for the source and for a word on what was changed
        resource.setDescription((article.description() == null || article.description().isBlank() ? "" : article.description() + ". ")
                + "From " + article.source() + ", " + article.licence() + ", shortened. Read on " + LocalDate.now() + ".");
        resource.setResourceType(ResourceType.DOCUMENTATION);
        resource.setUrl(article.url());
        resource.setSource(article.source());
        resource.setDifficulty("Intermediate");
        resource.setTopic("General");
        resource.setPublicationDate(LocalDate.now().toString());
        resources.save(resource);
        try {
            Section section = new Section();
            section.setId("sec-" + UUID.randomUUID().toString().substring(0, 8));
            section.setResourceId(resource.getId());
            section.setTitle(article.title());
            section.setSectionNumber(1);
            section.setPageStart(1);
            section.setPageEnd(1);
            sections.save(section);
            for (int i = 0; i < passages.size(); i++) {
                Chunk chunk = new Chunk();
                chunk.setId("chk-" + UUID.randomUUID().toString().substring(0, 8));
                chunk.setSectionId(section.getId());
                chunk.setResourceId(resource.getId());
                chunk.setContent(passages.get(i));
                chunk.setPageNumber(1);
                chunk.setChunkIndex(i + 1);
                chunk.setEmbedding(embeddings.get(i));
                chunks.save(chunk);
                tagger.tag(chunk.getId());
            }
            // Only now is it complete, so that half an article is never taken for a known one
            neo4jClient.query("MATCH (r:Resource {id: $id}) SET r.origin = $origin, r.licence = $licence")
                    .bind(resource.getId()).to("id").bind(ORIGIN).to("origin").bind(article.licence()).to("licence").run();
        } catch (RuntimeException e) {
            resources.deleteResourceWithCascade(resource.getId());
            throw e;
        }
        String topic = resources.findDominantDomainForResource(resource.getId());
        if (topic != null) resources.updateResourceTopicAndUrl(resource.getId(), topic, article.url());
        try {
            prerequisites.learnFrom(resource.getId());
        } catch (RuntimeException e) { // the article itself is stored and usable
            log.warn("No prerequisites were read from {}: {}", resource.getId(), e.getClass().getSimpleName());
        }
        return resource.getId();
    }

    /** The best passages about the concept come first where questions are made from them. */
    private void link(String resourceId, String concept, List<Double> embedding) {
        neo4jClient.query("""
                OPTIONAL MATCH (known:Concept) WHERE toLower(trim(known.name)) = toLower($name)
                WITH known ORDER BY CASE coalesce(known.status, 'VERIFIED') WHEN 'VERIFIED' THEN 0 ELSE 1 END, known.id LIMIT 1
                WITH coalesce(known.name, $name) AS name
                MERGE (c:Concept {name: name})
                ON CREATE SET c.id = randomUUID(), c.embedding = $embedding, c.status = 'CANDIDATE', c.domain = 'Suggested'
                SET c.origin = CASE WHEN coalesce(c.status, 'VERIFIED') = 'VERIFIED' THEN c.origin ELSE $origin END
                WITH c MATCH (r:Resource {id: $resource})
                MERGE (r)-[:ABOUT]->(c)
                MERGE (r)-[:COVERS]->(c)
                WITH c, r MATCH (ch:Chunk {resourceId: r.id}) WHERE ch.embedding IS NOT NULL
                MERGE (ch)-[m:MENTIONS]->(c)
                SET m.similarity = 2 * vector.similarity.cosine(ch.embedding, $embedding) - 1
                """)
                .bind(concept).to("name").bind(embedding).to("embedding").bind(ORIGIN).to("origin").bind(resourceId).to("resource").run();
    }

    private static DependencyException unavailable() {
        return new DependencyException(HttpStatus.SERVICE_UNAVAILABLE, "The AI service could not read the article. Please try again.");
    }
}
