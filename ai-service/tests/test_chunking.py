import pytest

from app.services.chunking import is_heading, split_text


def words(n, word="word"):
    return " ".join([word] * (n - 1)) + " end."


def embed(texts):
    """Texts are alike if they are about the same animal."""
    return [[1.0 + t.count("cat"), 1.0 + t.count("dog")] for t in texts]


def test_every_section_is_a_passage_with_its_heading():
    text = f"1. Mutex\n\n{words(40)}\n\n2. Semaphore\n\n{words(40)}\n\n{words(30)}\n\n3. Monitor\nA monitor holds {words(40)}"
    chunks = split_text(text, embed)
    assert [c.split("\n")[0] for c in chunks] == ["1. Mutex", "2. Semaphore", "3. Monitor"]


def test_small_sections_join_the_neighbour_that_is_alike():
    text = f"Cats\n\n{words(70, 'cat')}\n\nMore Cats\n\nA cat and another cat.\n\nDogs\n\n{words(70, 'dog')}"
    chunks = split_text(text, embed)
    assert len(chunks) == 2
    assert "More Cats" in chunks[0]


def test_text_without_headings_is_cut_where_the_subject_changes():
    chunks = split_text(f"{words(35, 'cat')} {words(35, 'cat').capitalize()}\n\n{words(70, 'dog')}", embed, same_subject=0.8)
    assert [("cat" in c.lower(), "dog" in c) for c in chunks] == [(True, False), (False, True)]


def test_long_text_is_cut_between_sentences_and_nothing_is_lost_or_repeated():
    text = " ".join(f"Sentence {i} is about e.g. Dr. Smith and version 2.5 of the system." for i in range(60))
    chunks = split_text(text, embed, max_words=100)
    assert len(chunks) > 5
    assert all(c.startswith("Sentence") and c.endswith("system.") and len(c.split()) <= 100 for c in chunks)
    assert " ".join(chunks) == text


def test_paragraphs_stay_whole_where_possible():
    text = "\n\n".join(f"Paragraph {i} starts here. {words(20)} {words(20).capitalize()}" for i in range(6))
    chunks = split_text(text, embed, max_words=80)
    assert "\n\n".join(chunks) == text
    assert all(c.startswith("Paragraph") for c in chunks)


def test_an_introduction_stays_with_its_list():
    text = f"{words(150, 'cat')}\n\nThe four conditions are:\n\n• {words(75, 'dog')}\n• {words(75, 'dog')}"
    chunks = split_text(text, embed)
    assert not any(c.endswith(":") for c in chunks)


def test_empty_text():
    assert split_text(" \n ", embed) == []


@pytest.mark.parametrize("line, expected", [
    ("Deadlock Prevention", True), ("6. Hardware Synchronization", True), ("## Mutex", True), ("What is a rootkit?", True),
    ("SNORT :", True), ("Metasploit Framework & Metasploitable 2 :", True), ("Unit 3 Memory Management", True),
    ("A mutex protects a section.", False), ("• Hold and wait", False), ("lock(mutex);", False), ("The conditions for this are the following:", False),
    ("1. System Scanning: It examines", False), ("Q: What is Snort?", False), ("25.09.2026", False), ("and then it continues", False),
])
def test_headings(line, expected):
    assert is_heading(line) is expected
