"""System design scenarios, behavioural questions and project questions: tasks without one right answer.

What a good answer addresses is described by criteria. Their anchors are compared by meaning with the sentences of the
student, so any design that addresses a criterion counts, whichever way it does so.
"""
from dataclasses import dataclass
from typing import Dict, Tuple

from app.knowledge.coding import Criterion
from app.knowledge.competencies import (
    ADVANCED, APPLY, COMMUNICATE, EXPLAIN, FOUNDATIONAL, INTERMEDIATE, SOLVE, TRADE_OFF)


@dataclass(frozen=True)
class Scenario:
    id: str
    title: str
    level: str
    prompt: str
    criteria: Tuple[Criterion, ...]
    minutes: int = 35


def _scenario(id: str, title: str, level: str, prompt: str, own: Tuple[Criterion, ...]) -> Scenario:
    return Scenario(id, title, level, prompt, (
        Criterion("requirements", COMMUNICATE, "Clarifies what the system has to do and how large it gets",
                  "Before any component: which requirements and which numbers would you ask for, and what do you assume?",
                  ("First I clarify the functional requirements and how many users there are.", "I assume a hundred requests per second, with many more reads than writes.",
                   "The most important non-functional requirements are low latency and high availability.")),
        *own,
        Criterion("reliability", APPLY, "Says what happens when a part fails",
                  "Pick the component that hurts most when it fails. What do users notice, and how does the system recover?",
                  ("If a server fails, the load balancer sends requests to the others.", "The database is replicated so that a replica can take over when the primary fails.",
                   "Failed requests are retried with a growing delay.")),
        Criterion("trade-offs", TRADE_OFF, "Names an alternative and the price of a decision",
                  "Take the decision you are least sure about. What was the alternative, and what do you pay for your choice?",
                  ("I choose this because it is simpler, although it costs consistency.", "The alternative would be faster but harder to operate.",
                   "The downside of this approach is that data can be stale for a moment.")),
        Criterion("observability", APPLY, "Says how problems in operation are noticed", "The system is live. How do you notice that something is wrong before users complain?",
                  ("I would monitor latency, error rate and queue length and alert on them.", "Logs and traces help to find the cause of slow requests."), core=False),
        Criterion("security", APPLY, "Addresses misuse or access rights", "How could somebody misuse this system, and what stops them?",
                  ("Requests are authenticated and rate limited to prevent abuse.", "Only the owner may read or change the data."), core=False),
    ))


SCENARIOS: Tuple[Scenario, ...] = (
    _scenario("url-shortener", "URL shortener", INTERMEDIATE,
              "Design a service that turns long web addresses into short ones and redirects visitors. Say what you would clarify first, then "
              "describe the interface, the data, the components and how it grows.",
              (Criterion("interface", APPLY, "Describes the operations of the service", "Which requests does the service accept, and what does it answer?",
                         ("A POST request creates a short link and a GET request on the code redirects to the original address.", "The API has an endpoint to create links and one that redirects.")),
               Criterion("data", APPLY, "Describes what is stored and how it is found", "What exactly do you store, and by which key do you look it up?",
                         ("A table maps the short code to the long URL, with the code as the primary key.", "A key-value store fits because we only look up by the code.")),
               Criterion("key-generation", SOLVE, "Generates codes without collisions", "Two servers create a link at the same moment. How do you make sure that they never use the same code?",
                         ("I encode a unique counter in base 62.", "I hash the URL and check for collisions before storing it.", "Each server reserves a range of ids.")),
               Criterion("scaling", APPLY, "Serves many reads", "A link goes viral and gets fifty thousand visits per second. Which part breaks first, and what do you do?",
                         ("Popular links are kept in a cache such as Redis, so that most redirects do not reach the database.", "Stateless servers behind a load balancer can be added as needed.")))),
    _scenario("ticket-booking", "Ticket booking", ADVANCED,
              "Design a system that sells tickets for concerts with numbered seats. Popular concerts sell out within minutes. Say what you would "
              "clarify first, then describe the design.",
              (Criterion("data", APPLY, "Models events, seats and bookings", "Which entities do you store, and how do you represent that a seat is taken?",
                         ("There are tables for events, seats and bookings, and each seat has a status.", "A unique constraint on event and seat prevents two bookings.")),
               Criterion("double-booking", SOLVE, "Prevents that a seat is sold twice", "Two people click on the same seat in the same second. Walk me through what happens.",
                         ("The seat is locked in a transaction, so that only one of the two bookings succeeds.", "An atomic update changes the status only if the seat is still free.",
                          "The seat is reserved for a few minutes while the customer pays.")),
               Criterion("load-peak", APPLY, "Copes with the rush at the start of sales", "A hundred thousand people press the button at ten o'clock. What happens to your system?",
                         ("A waiting room or a queue lets users in at the rate that the system can handle.", "Static pages are served by a CDN and only the booking reaches the servers.")),
               Criterion("payment", SOLVE, "Handles a payment that fails or is reported late", "The payment succeeds, but the confirmation never reaches your system. What is the state of the seat?",
                         ("Payments use an idempotency key, so that a retry does not charge twice.", "The reservation expires and the seat is released when the payment fails.",
                          "A background job checks open payments with the payment provider.")))),
    _scenario("notification-service", "Notification service", INTERMEDIATE,
              "Design a service that other teams use to send emails, text messages and push notifications to users. Say what you would clarify "
              "first, then describe the design.",
              (Criterion("interface", APPLY, "Describes how other teams use it", "What does another team have to send you, and when do they get an answer?",
                         ("Other services call an API with the user, the template and the channel.", "The service accepts the request, returns an id and sends the message later.")),
               Criterion("async", SOLVE, "Separates accepting from sending", "The email provider needs three seconds per message. What does the calling team notice of that?",
                         ("Messages are put into a queue and workers send them asynchronously.", "Each channel has its own queue so that a slow provider does not block the others.")),
               Criterion("data", APPLY, "Stores preferences and the status of messages", "A user says that a message never arrived. What can you look up?",
                         ("The status of every notification is stored, such as sent, failed or delivered.", "User preferences decide which channels may be used.")),
               Criterion("duplicates", SOLVE, "Avoids sending twice", "A worker crashes right after it has sent an email. What happens next?",
                         ("Each message has a unique id, so that a repeated message is recognised and not sent again.", "Consumers are idempotent.")))),
    _scenario("file-storage", "File storage", ADVANCED,
              "Design a service in which users store files and open them on several devices. Say what you would clarify first, then describe the design.",
              (Criterion("separation", APPLY, "Stores content and metadata separately", "Where do you put a 2 GB video, and where its name and owner?",
                         ("The content goes to object storage, while names, owners and versions are kept in a database.",)),
               Criterion("upload", SOLVE, "Handles large and interrupted uploads", "The connection breaks after 1.9 of 2 GB. What does the user have to do?",
                         ("Files are uploaded in chunks, so that an interrupted upload continues where it stopped.", "The client uploads directly to the object storage with a signed URL.")),
               Criterion("sync", SOLVE, "Keeps devices in step and handles conflicts", "The same file is changed on two devices without a connection. What happens when both are online again?",
                         ("Each file has a version number, and a conflict creates a second copy.", "Devices are notified of changes and download only the parts that changed.")),
               Criterion("scaling", APPLY, "Grows with the amount of data", "The metadata no longer fits on one database server. How do you divide it?",
                         ("The metadata is sharded by user.", "Popular files are delivered through a CDN.")))),
)
SCENARIO_BY_ID: Dict[str, Scenario] = {s.id: s for s in SCENARIOS}


# --- behavioural ----------------------------------------------------------------------------------

BEHAVIOURAL_CRITERIA: Tuple[Criterion, ...] = (
    Criterion("situation", COMMUNICATE, "Describes one concrete situation", "Choose one particular case. When was it, what was the project, and what was at stake?",
              ("In my third year we built an app for a course project with four people.", "Two weeks before the deadline our database lost data during my internship.")),
    Criterion("own-actions", SOLVE, "Says what the student did personally", "You described what the team did. Which part was your own, and what exactly did you do?",
              ("I talked to him, analysed the logs and rewrote the part that failed.", "I suggested splitting the work and took over the tests.", "I decided to call a meeting.")),
    Criterion("result", COMMUNICATE, "Says how it ended", "How did it end? Is there anything that you can measure or that others noticed?",
              ("As a result we delivered on time and the error rate dropped by half.", "In the end the feature was released and is still in use.", "We missed the deadline by one week.")),
    Criterion("reflection", SOLVE, "Says what was learned", "Looking back, what would you do differently, and have you done so since?",
              ("I learned to ask for help earlier, and I have done that since.", "Next time I would write the tests first.", "In hindsight I should have spoken up sooner.")),
)


@dataclass(frozen=True)
class Behavioural:
    id: str
    theme: str
    level: str
    question: str


BEHAVIOURALS: Tuple[Behavioural, ...] = (
    Behavioural("failure", "learning from failure", FOUNDATIONAL, "Tell me about something technical that you got badly wrong. What happened, and what did you do then?"),
    Behavioural("conflict", "conflict", INTERMEDIATE, "Tell me about a time when you disagreed with someone in your team about a technical decision. How did you settle it?"),
    Behavioural("ownership", "ownership", INTERMEDIATE, "Tell me about a problem that nobody had asked you to solve, and that you solved anyway."),
    Behavioural("deadline", "working under pressure", FOUNDATIONAL, "Tell me about a deadline that you were not going to meet. When did you notice, and what did you do?"),
    Behavioural("unknown", "learning quickly", FOUNDATIONAL, "Tell me about a time when you had to work with a technology you knew nothing about."),
    Behavioural("teammate", "teamwork", INTERMEDIATE, "Tell me about a team member who did not do their part. What did you do?"),
    Behavioural("feedback", "receiving criticism", INTERMEDIATE, "What is the hardest criticism of your work you have received, and what did you do with it?"),
    Behavioural("priorities", "setting priorities", ADVANCED, "Tell me about a time when you deliberately left something undone that others expected from you."),
)
BEHAVIOURAL_BY_ID: Dict[str, Behavioural] = {b.id: b for b in BEHAVIOURALS}


# --- projects -------------------------------------------------------------------------------------
# {project} and {subject} are filled from what the student wrote about the project, never from anything else.

def _reasons(probe: str) -> Criterion:
    return Criterion("reasons", TRADE_OFF, "Gives the reasons for a decision and an alternative", probe,
                     ("We chose it because it fits our data and the team already knew it.", "The alternative was simpler but would not have handled concurrent updates.",
                      "Compared with the other option it was slower but more reliable."))


_CONTRIBUTION = Criterion("contribution", COMMUNICATE, "Separates the student's own part from the rest", "Which part of this did you write yourself, and which part came from others or from a tutorial?",
                          ("I implemented the backend and the database schema myself.", "My part was the authentication, while a teammate built the user interface."))
_FAILURE = Criterion("failure", SOLVE, "Says what happens when something fails", "What happens to a user when that part fails in the middle of a request?",
                     ("If the connection breaks, the client reconnects and loads the missing data.", "When the service is down the request fails and is retried later.",
                      "The user would see an error because we did not handle that case."))
_GROWTH = Criterion("growth", SOLVE, "Finds the first bottleneck under more load", "A thousand times more users arrive tomorrow. What breaks first, and how would you know?",
                    ("The database would be the first bottleneck because every request writes to it.", "I would add a cache and move the slow work to a queue."))
_MECHANISM = Criterion("mechanism", EXPLAIN, "Explains how it works, step by step", "Follow one request through the system. Which parts does it touch, in which order?",
                       ("The browser sends the request to the server, which checks the token and then reads from the database.", "First the file is split, then each part is embedded and stored."))


@dataclass(frozen=True)
class ProjectQuestion:
    id: str
    level: str
    about: str  # PROJECT, TECHNOLOGY or STATEMENT: what {subject} stands for
    question: str
    criteria: Tuple[Criterion, ...]


PROJECT_QUESTIONS: Tuple[ProjectQuestion, ...] = (
    ProjectQuestion("architecture", FOUNDATIONAL, "PROJECT", "Walk me through the architecture of {project}. Which parts does it have, and what happens when a user does the most important thing with it?",
                    (_MECHANISM, _CONTRIBUTION, _reasons("Which of these parts would you build differently today, and why did you choose it then?"))),
    ProjectQuestion("technology", INTERMEDIATE, "TECHNOLOGY", "You used {subject} in {project}. Why {subject}, and what would have spoken against it?",
                    (_reasons("Which alternative to {subject} did you consider, and what would it have done better?"), _MECHANISM, _FAILURE)),
    ProjectQuestion("statement", INTERMEDIATE, "STATEMENT", "Your description of {project} says: \"{subject}\" How does that work in detail, and why did you do it that way?",
                    (_MECHANISM, _reasons("What else could you have done instead, and what would have been worse about it?"), _FAILURE)),
    ProjectQuestion("load", ADVANCED, "PROJECT", "Suppose {project} gets a thousand times as many users overnight. What breaks first, and what do you do about it?",
                    (_GROWTH, _reasons("What does your solution cost, and when would it not be worth it?"), _FAILURE)),
    ProjectQuestion("hardest", INTERMEDIATE, "PROJECT", "What was the hardest technical problem in {project}, and how did you find the solution?",
                    (Criterion("problem", SOLVE, "Describes a concrete technical problem and its cause", "What exactly went wrong, and what turned out to be the cause?",
                               ("The problem was that two users edited the same record and one change was lost.", "It turned out that the query was slow because an index was missing.")),
                     _CONTRIBUTION, _reasons("Which other solutions did you try or reject, and why?"))),
    ProjectQuestion("concurrent", ADVANCED, "PROJECT", "Two users change the same thing in {project} at the same moment. What happens in your implementation?",
                    (_MECHANISM, Criterion("consistency", SOLVE, "Says how conflicting changes are handled", "Whose change survives, and does the other user find out?",
                                           ("The last write wins, so the first change is lost.", "A version number detects the conflict and the second user has to reload.", "We lock the row while it is changed.")),
                     _reasons("What would it cost to handle that better?"))),
)
PROJECT_QUESTION_BY_ID: Dict[str, ProjectQuestion] = {q.id: q for q in PROJECT_QUESTIONS}
