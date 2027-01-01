# EduGraph demo script (about 10 minutes)

Files in this folder:

- `dbms-transactions-and-indexing.pdf`
- `computer-networks-tcp-udp-web.pdf`
- `old-handout-with-mistakes.pdf` (wrong on purpose, only for the optional part at the end)

The texts were written for this demo and may be shared freely.

**Before you start:** backend, AI service, frontend, Docker and the internet connection are running. Pick **student-a** at the bottom of the sidebar, so that the demo starts without old answers. The questions below were the same in every test with a new learner. If a different one appears, use the spare answers at the end.

## 1. Upload the notes (2 min)

1. Open **Library & Curriculum** and choose **Add material**.
2. Upload both PDFs, one after the other. Leave the topic on automatic.
3. Point out that the files sort themselves into **DBMS** and **Networks**.
4. Open each file and show **Prerequisites found here**, for example *Transactions → ACID Properties* and *DNS → HTTP*. They were read from sentences in the text.

## 2. Ask the material (1 min)

Open **Paths & GraphRAG** and ask:

> Why does an index slow down writes?

The answer quotes the database notes and names the page.

## 3. Prepare for any role (2 min)

1. Open **Interview Prep** and choose a role. Type `Cybersecurity Analyst`, or let the audience pick one.
2. While it reads current postings (10 to 40 seconds), explain that there is no fixed list of roles.
3. Open **Requirements**. Every skill shows in how many postings it is asked for, with quotes and links.
4. Open **Study texts**. Texts for missing skills arrive in the background. Go on with the next step meanwhile.

## 4. An interview that reacts (3 min)

1. Go back to **Roles and jobs**, add another entry and choose **One job, with its description**. The title is `Junior Backend Developer`, the description is:

```text
Requirements:
- Good understanding of relational databases and SQL, including transactions and indexes
- Knowledge of computer networks: TCP/IP, DNS and HTTP
- Programming in Java or Python
- Data structures and algorithms
Nice to have:
- Docker
Responsibilities:
- Debug problems in production
0-2 years of experience.
```

2. Choose **Start an interview**, then **Technical fundamentals**, and under **About** pick **Computer Networks**.

**First question, about the OSI model.** This answer contains one mistake on purpose, in the last sentence:

> The OSI model describes network communication in seven layers: physical, data link, network, transport, session, presentation and application. Each layer uses the services of the layer below it and hides the details from the layer above it. If a cable is broken, the problem is at the application layer.

The interviewer quotes the wrong sentence and asks whether it really holds.

**Second answer:**

> My statement does not hold. If a cable is broken, the problem is at the physical layer. If the address of a server cannot be reached, the problem is at the network layer. If a web page answers with an error code, the problem is at the application layer.

The app says that it could not verify this answer. Tell the audience why: it does not mark an answer as right or wrong when it is not sure.

**Third answer:**

> The OSI model describes network communication in seven layers, from the physical layer up to the application layer. The TCP-IP model is the one that the internet uses in practice, and its application layer covers the session, presentation and application layers of the OSI model.

This one is complete, so the next question is harder and about a new topic. Choose **End interview** and show the evaluation (88% in the tests), with the wrong sentence next to the sentence from the notes.

## 5. Code that really runs (2 min)

Start a second interview for the same job: **Coding**, in Python. The first problem is *Merge overlapping intervals*. This program has a mistake:

```python
n = int(input())
intervals = sorted(tuple(map(int, input().split())) for _ in range(n))
merged = []
for start, end in intervals:
    if merged and start < merged[-1][1]:
        merged[-1][1] = max(merged[-1][1], end)
    else:
        merged.append([start, end])
for start, end in merged:
    print(start, end)
```

Run it, and some tests fail. Intervals that only touch are not merged. Change `<` to `<=`, run it again, and send it with this explanation:

> I sort the intervals by their start. Then I go through them once. If the next interval starts before or at the end of the last merged one, I extend it, otherwise I start a new one. Sorting takes O(n log n) time, the pass takes O(n), and the result needs O(n) space.

All 7 tests pass, and the next problem is harder.

## 6. Close (1 min)

Open **Plan** and **Progress** for the job. They changed with the two interviews. Then show the study texts of the role from step 3, which should be there by now.

## Optional: check your own words, and your sources (3 min)

**Explain back.** Open **Paths & GraphRAG**, go to ACID Properties and choose **Explain back**. First send an answer with a mistake:

> Atomicity means that all operations of a transaction are applied or none of them. Durability means that the changes of a committed transaction are lost after a power failure.

The app names the wrong sentence and puts the sentence from the notes next to it. Then replace "are lost after" with "survive" and send it again: no misconception, and both points count as covered.

**Sources that disagree.** Do this last, because the handout stays in the library and is wrong on purpose. Upload `old-handout-with-mistakes.pdf` and open **Insights & Conflicts**. The page compares the sources by itself and lists two contradictions, about UDP and about durability, each with both sentences. Delete the handout afterwards, otherwise its mistakes count as study material.

## Better not shown

- **A fundamentals interview on Databases and SQL only.** It starts with a clumsy question about "Database".
- **The interview of step 4 on a brand-new database.** There the first question is about the TCP-IP model instead of the OSI model, so the prepared answers do not fit.

## Spare answers

**IP:** IP gives each device an address and moves packets from the sender to the receiver across several networks. IP is a best-effort protocol. It does not guarantee that a packet arrives, and packets can arrive in a different order than they were sent.

**UDP:** UDP is a connectionless protocol of the transport layer. It sends packets without a handshake, without confirmation and without retransmission. UDP is useful when speed matters more than completeness, for example in video calls and online games.

**DNS:** DNS translates a name such as example.com into an IP address. The computer asks a resolver, and the resolver asks a root server, the server of the top-level domain and the authoritative server. Answers are cached for a time that is called time to live.

**HTTP:** HTTP is the protocol of the web. The client sends a request with a method and a path, and the server sends back a status code and the content. HTTP is stateless, so web applications add state with cookies or tokens.
