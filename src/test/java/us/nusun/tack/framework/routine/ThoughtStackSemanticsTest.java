package us.nusun.tack.framework.routine;

import dev.langchain4j.data.message.ToolExecutionResultMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import us.nusun.tack.framework.inference.ActionEvidence;

import java.time.Instant;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ThoughtStackSemanticsTest {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void oneActRetainsDistinctSourcesForAnExactLocatorAcrossRecovery(boolean deferred) {
        var stack = new ThoughtStack();
        stack.push(frame("root", 300));
        var evidence = new ActionEvidence(List.of(
                observation("list", "item-7 item-7"),
                observation("list", "item-7"),
                observation("partial", "item-70"),
                observation("inspect", "verified item-7")));
        if (deferred) stack.deferAct(stack.leaf(), "lookup", "Found item-7", evidence);
        var result = stack.synthesize(stack.leaf(), answer(List.of(candidate("item", "item-7"))),
                deferred ? ActionEvidence.EMPTY : evidence, Instant.now());
        assertEquals(List.of(new ThoughtFrame.Identifier(1, "item", "item-7", "list"),
                new ThoughtFrame.Identifier(2, "item", "item-7", "inspect")), result.identifiers());
        assertEquals("[[ref:1]] [[ref:2]]", stack.rewrite("root", "[[ref:1]] [[ref:2]]").content());
        assertEquals(evidence.locatorSource("item-7").orElseThrow(), evidence.locatorSources("Found item-7").get("item-7"));
    }

    @Test
    void repeatedSourcesShareTheExistingDeferredReceiptLimit() {
        var stack = new ThoughtStack();
        stack.push(frame("root", 3000));
        var evidence = new ActionEvidence(IntStream.range(0, 100)
                .mapToObj(i -> observation("lookup-" + i, "item-7")).toList());
        stack.deferAct(stack.leaf(), "lookup", "item-7", evidence);
        var recovered = stack.synthesize(stack.leaf(), answer(List.of(candidate("item", "item-7"))),
                ActionEvidence.EMPTY, Instant.now());
        assertEquals(64, recovered.identifiers().size());
        assertEquals("lookup-36", recovered.identifiers().getFirst().source());
        assertEquals("lookup-99", recovered.identifiers().getLast().source());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void reconfirmedSourcesKeepTheirNumbersInLastObservationOrder(boolean deferred) {
        var stack = new ThoughtStack();
        stack.push(frame("root", 100));
        var proposal = answer(List.of(candidate("item", "item-7")));
        var list = observation("list", "item-7");
        var read = observation("read", "item-7");
        var initial = stack.synthesize(stack.leaf(), proposal, new ActionEvidence(List.of(list, read)), Instant.now());
        var evidence = new ActionEvidence(List.of(list, read, list));
        assertEquals("list", evidence.locatorSource("item-7").orElseThrow());
        assertEquals("list", evidence.locatorSources("item-7").get("item-7"));
        if (deferred) stack.deferAct(initial, "lookup", "item-7", evidence);
        var refreshed = stack.synthesize(initial, proposal, deferred ? ActionEvidence.EMPTY : evidence, Instant.now());
        assertEquals(initial.identifiers().reversed(), refreshed.identifiers());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void singleReceiptBudgetKeepsTheLastObservation(boolean deferred) {
        var stack = new ThoughtStack();
        stack.push(frame("root", 25));
        var evidence = new ActionEvidence(List.of(
                observation("list", "item-7"), observation("read", "item-7"), observation("list", "item-7")));
        if (deferred) stack.deferAct(stack.leaf(), "lookup", "item-7", evidence);
        var result = stack.synthesize(stack.leaf(), answer(List.of(candidate("item", "item-7"))),
                deferred ? ActionEvidence.EMPTY : evidence, Instant.now());
        assertEquals(List.of("list"), result.identifiers().stream().map(ThoughtFrame.Identifier::source).toList());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void reconfirmationAcrossActsRefreshesDeferredReceipts(boolean deferLast) {
        var stack = new ThoughtStack();
        stack.push(frame("root", 25));
        var list = new ActionEvidence(List.of(observation("list", "item-7")));
        var read = new ActionEvidence(List.of(observation("read", "item-7")));
        stack.deferAct(stack.leaf(), "first", "item-7", list);
        stack.deferAct(stack.leaf(), "second", "item-7", read);
        if (deferLast) stack.deferAct(stack.leaf(), "third", "item-7", list);
        var result = stack.synthesize(stack.leaf(), answer(List.of(candidate("item", "item-7"))),
                deferLast ? ActionEvidence.EMPTY : list, Instant.now());
        assertEquals("list", result.identifiers().getFirst().source());
    }

    @Test
    void aCitationStillOutranksAReconfirmedSource() {
        var stack = new ThoughtStack();
        stack.push(frame("root", 25));
        var item = List.of(candidate("item", "item-7"));
        var list = observation("list", "item-7");
        var read = observation("read", "item-7");
        var initial = stack.synthesize(stack.leaf(), answer(item), new ActionEvidence(List.of(read)), Instant.now());
        var cited = new ActSynthesisResult("Keep [[ref:1]]", "", "", false, 0.0, item, null);
        var result = stack.synthesize(initial, cited, new ActionEvidence(List.of(list, read, list)), Instant.now());
        assertEquals(initial.identifiers(), result.identifiers());
        assertEquals("Keep [[ref:1]]", result.content());
    }

    @Test
    void reconfirmationPrecedesDeferredReceiptEviction() {
        var stack = new ThoughtStack();
        stack.push(frame("root", 3000));
        var evidence = new ActionEvidence(IntStream.concat(IntStream.range(0, 64), IntStream.of(0, 64))
                .mapToObj(i -> observation("lookup-" + i, "item-7")).toList());
        stack.deferAct(stack.leaf(), "lookup", "item-7", evidence);
        var result = stack.synthesize(stack.leaf(), answer(List.of(candidate("item", "item-7"))),
                ActionEvidence.EMPTY, Instant.now());
        assertEquals(64, result.identifiers().size());
        assertEquals("lookup-2", result.identifiers().getFirst().source());
        assertEquals("lookup-0", result.identifiers().get(62).source());
        assertEquals("lookup-64", result.identifiers().getLast().source());
    }

    @Test
    void structuredLinksUseLastObservationOrderButPreserveFirstSourceLookup() {
        var stack = new ThoughtStack();
        stack.push(frame("root", 40));
        String resource = "{\"number\":5,\"url\":\"https://example.org/changes/5\"}";
        var evidence = new ActionEvidence(List.of(
                observation("list", resource), observation("read", resource), observation("list", resource)));
        assertEquals("list", evidence.numberedLink("#5").orElseThrow().source());
        var result = stack.synthesize(stack.leaf(), answer(List.of(candidate("item", "#5"))), evidence, Instant.now());
        assertEquals(List.of("list"), result.identifiers().stream().map(ThoughtFrame.Identifier::source).toList());
    }

    @Test
    void numberedLinkRequiresStructuredEvidenceFromEachSource() {
        var stack = new ThoughtStack();
        stack.push(frame("root", 250));
        String url = "https://example.org/changes/5";
        String resource = "{\"number\":5,\"url\":\"" + url + "\"}";
        var evidence = new ActionEvidence(List.of(observation("list", resource),
                observation("mention", url), observation("read", resource)));
        var result = stack.synthesize(stack.leaf(), answer(List.of(candidate("item", "#5"))), evidence, Instant.now());
        assertEquals(List.of("list", "read"), result.identifiers().stream().map(ThoughtFrame.Identifier::source).toList());
    }

    private static ToolExecutionResultMessage observation(String tool, String text) {
        return ToolExecutionResultMessage.builder().id(tool).toolName(tool).isError(false).text(text).build();
    }

    @Test
    void technicalBracketsStayLiteralInMemoryAndSummaries() {
        var stack = new ThoughtStack();
        stack.push(frame("root", 200));
        capture(stack, List.of(candidate("known", "Kx41_Z")));
        String literal = "items[0] response.results[2].id [200] [1] [1, 2] [[3]] [?]";
        String text = literal + " [[ref:1]] [[ref:2]] [[ref:bad]]";
        String expected = literal + " [[ref:1]] [[ref:?]] [[ref:?]]";
        assertEquals(expected, stack.rewrite("root", text).content());
        assertEquals(expected, ThoughtBudget.visibleSummary(text, stack.frames()));
    }

    @Test
    void consolidationKeepsLateInstructionsAndRefreshesASaturatedParent() {
        var stack = new ThoughtStack();
        var old = IntStream.rangeClosed(1, 23).mapToObj(i -> {
            var id = new ThoughtFrame.Identifier(i, "original", "id-" + i);
            int padding = (i == 23 ? 111 : 103) - id.display().length() - 1;
            return new ThoughtFrame.Identifier(i, id.label(), id.value() + "x".repeat(padding));
        }).toList();
        stack.push(new ThoughtFrame("p", "parent", "", 1200, "", Instant.now(), old));
        assertEquals(2377, stack.leaf().identifierChars());
        var incoming = IntStream.rangeClosed(24, 34)
                .mapToObj(i -> new ThoughtFrame.Identifier(i, "recent", "fresh-" + i)).toList();
        stack.push(new ThoughtFrame("c", "child", "", 400, "", Instant.now(), incoming));
        String next = "Use [[ref:1]] for context. Correct [[ref:24]] and review [[ref:33]] and [[ref:34]] independently.";
        String content = "x".repeat(3414 - next.length()) + next;

        var merged = stack.consolidate(stack.parentOfLeaf(), stack.leaf(), content, null, null, Instant.now());

        assertEquals(content, merged.content());
        assertTrue(merged.identifiers().contains(old.getFirst()));
        assertTrue(merged.identifiers().containsAll(incoming));
        assertTrue(merged.identifierChars() <= 2400);
    }

    @Test
    void aliasesRespectExclusionInvalidationAndToolProvenance() {
        var stack = new ThoughtStack();
        stack.push(frame("parent", 200));
        capture(stack, List.of(candidate("first", "Kx41_Z"), candidate("second", "ABC-14")));
        stack.push(frame("child", 200));
        capture(stack, List.of(candidate("duplicate", "Kx41_Z"), candidate("obsolete", "ABC-14"),
                candidate("unneeded", "AbQ-39")));
        var other = new ActionEvidence(List.of(ToolExecutionResultMessage.builder().id("inspect")
                .toolName("inspect").isError(false).text("Kx41_Z").build()));
        stack.synthesize(stack.leaf(), answer(List.of(candidate("observed", "Kx41_Z"))), other, Instant.now());

        var merged = stack.consolidate(stack.parentOfLeaf(), stack.leaf(),
                "[[ref:1]] [[ref:2]] [[ref:3]] [[ref:4]] [[ref:5]] [[ref:6]] [[ref:999999999999999]]", List.of(2), List.of(5), Instant.now());

        assertEquals("[[ref:1]] [[ref:?]] [[ref:1]] [[ref:?]] [[ref:?]] [[ref:6]] [[ref:?]]", merged.content());
        assertEquals(List.of("list", "inspect"), merged.identifiers().stream().map(ThoughtFrame.Identifier::source).toList());
        assertEquals("[[ref:1]] [[ref:?]] [[ref:?]] [[ref:6]]", ThoughtBudget.visibleSummary("[[ref:1]] [[ref:3]] [[ref:5]] [[ref:6]]", stack.frames()));
    }

    @Test
    void aGuessCannotBecomeACitationToANewlyAllocatedNumber() {
        var stack = new ThoughtStack();
        stack.push(frame("root", 100));
        var evidence = new ActionEvidence(List.of(ToolExecutionResultMessage.builder().id("find")
                .toolName("list").isError(false).text("AbQ-39").build()));
        var proposal = List.of(candidate("item", "AbQ-39"));
        var first = stack.synthesize(stack.leaf(), new ActSynthesisResult("See [[ref:1]]", "", "", false,
                0.0, proposal, null), evidence, Instant.now());
        assertEquals("See [[ref:?]]", first.content());
        assertEquals(1, first.identifiers().getFirst().reference());
        var last = stack.synthesize(first, new ActSynthesisResult("Still [[ref:1]]", "", "", false,
                0.0, proposal, List.of(1)), evidence, Instant.now());
        assertTrue(last.identifiers().isEmpty());
        assertEquals("Still [[ref:?]]", last.content());
    }

    @Test
    void newerCitedEvidenceWinsWhenEvenTheCitationsExceedCapacity() {
        var stack = new ThoughtStack();
        stack.push(frame("parent", 20));
        capture(stack, List.of(candidate("project", "Kx41_Z")));
        stack.push(frame("child", 20));
        capture(stack, List.of(candidate("item", "AbQ-39")));
        var merged = stack.consolidate(stack.parentOfLeaf(), stack.leaf(), "Keep [[ref:1]] and [[ref:2]]", null, null, Instant.now());
        assertEquals("Keep [[ref:?]] and [[ref:2]]", merged.content());
        assertEquals(List.of(2), merged.identifiers().stream().map(ThoughtFrame.Identifier::reference).toList());
    }

    @Test
    void repeatedSynthesisAndGraduationStayBoundedAndKeepFreshEvidence() {
        var stack = new ThoughtStack();
        stack.push(frame("parent", 64));
        for (int i = 1; i <= 64; i++) {
            stack.push(frame("child", 32));
            String value = "item-" + i;
            var evidence = new ActionEvidence(List.of(ToolExecutionResultMessage.builder().id("read")
                    .toolName("read").isError(false).text(value).build()));
            var child = stack.synthesize(stack.leaf(), answer(List.of(candidate("latest", value))), evidence, Instant.now());
            String next = "Verify [[ref:" + i + "]].";
            var parent = stack.consolidate(stack.parentOfLeaf(), child, "Begin. " + "history ".repeat(80) + next,
                    null, null, Instant.now());
            assertTrue(parent.content().startsWith("Begin.") && parent.content().endsWith(next));
            assertTrue(parent.content().length() <= 256 && parent.identifierChars() <= 128);
            assertEquals(value, parent.identifiers().getLast().value());
            assertEquals(1, stack.frames().size());
        }
    }

    @Test
    void compactionDoesNotSplitCitationsOrSurrogatePairs() {
        var stack = new ThoughtStack();
        stack.push(frame("root", 4));
        assertEquals("A[[ref:?]]B", stack.rewrite("root", "A[[ref:12345678901234567890]]B").content());
        assertEquals("First … latest", stack.rewrite("root", "First[[ref:1]]more-history[[ref:2]]latest").content());
        assertEquals("aaaaa … bbbbbb", stack.rewrite("root", "aaaaa🚀more-history🚀bbbbbb").content());
    }

    @Test
    void aChildCanKeepTheNewReceiptWhileTheParentReferenceBudgetIsFull() {
        var stack = new ThoughtStack();
        stack.push(frame("parent", 38));
        capture(stack, List.of(candidate("project", "Kx41_Z"), candidate("task", "ABC-14")));
        var parent = stack.leaf();
        var receipt = "3aaba681-a57e-4684-b185-c25139330e75";
        var evidence = new ActionEvidence(List.of(ToolExecutionResultMessage.builder().id("t3")
                .toolName("submit").isError(false).text(receipt).build()));
        var answer = answer(List.of(candidate("submission", receipt)));
        stack.synthesize(parent, new ActSynthesisResult("Need [[ref:1]] and [[ref:2]]", "", "", false, 0.0,
                answer.identifiers(), null), evidence, Instant.now());
        assertEquals(parent.identifiers(), stack.leaf().identifiers());
        stack.push(frame("submission", 100));
        stack.synthesize(stack.leaf(), answer, evidence, Instant.now());
        assertEquals(receipt, stack.leaf().identifiers().getFirst().value());
        assertEquals(parent.identifiers(), stack.parentOfLeaf().identifiers());
    }

    @Test
    void newThoughtFramesHaveUpdatedAtMetadata() {
        ThoughtFrame frame = new ThoughtFrame("t1", "scope-name", "Purpose", 100, "content");

        assertTrue(frame.updatedAt() != null);
    }

    @Test
    void interruptedReceiptsStayBoundedAcrossFailedChildConsolidation() {
        var stack = new ThoughtStack();
        stack.push(frame("root", 100));
        stack.push(frame("work", 100));
        for (int i = 0; i < 8; i++) {
            String result = "hidden-" + i + " " + "x".repeat(200_000) + " whole-id-" + i + " receipt-" + i;
            var evidence = new ActionEvidence(List.of(ToolExecutionResultMessage.builder().id("call")
                    .toolName("write-" + i).text(result).isError(false).build()));
            stack.deferAct(stack.leaf(), "write", "old ".repeat(2048) + evidence.interruptedActionObservations(), evidence);
        }
        stack.deferConsolidation(stack.parentOfLeaf(), stack.leaf());
        String pending = stack.deferredContext();
        assertTrue(pending.length() <= 4 * 4096 + 6);
        assertTrue(pending.contains("receipt-7") && !pending.contains("receipt-0"));
        var recovered = stack.synthesize(stack.leaf(), answer(List.of(
                candidate("new", "receipt-7"), candidate("evicted", "receipt-0"),
                candidate("substring", "id-7"), candidate("missing", "made-up"))),
                ActionEvidence.EMPTY, Instant.now());
        assertEquals(List.of(new ThoughtFrame.Identifier(1, "new", "receipt-7", "write-7")), recovered.identifiers());
        assertTrue(stack.deferredContext().isEmpty());
    }

    @Test
    void deferredRecoveryCannotLookUpHiddenEvidenceOrPartialTokens() {
        var stack = new ThoughtStack();
        stack.push(frame("root", 200));
        String report = "old-id " + "history ".repeat(2000) + " recent-id fragment #42 ghp_abc";
        var evidence = new ActionEvidence(List.of(ToolExecutionResultMessage.builder().id("one").toolName("read")
                .text("old-id recent-id full-fragment #42 ghp_abc").isError(false).build()));
        stack.deferAct(stack.leaf(), "read", report, evidence);
        assertTrue(stack.deferredContext().length() <= 4096);
        var updated = stack.synthesize(stack.leaf(), answer(List.of(
                candidate("prior", "old-id"), candidate("recent", "recent-id"),
                candidate("partial", "fragment"), candidate("number", "#42"), candidate("unsafe", "ghp_abc"))),
                ActionEvidence.EMPTY, Instant.now());
        assertEquals(List.of(new ThoughtFrame.Identifier(1, "recent", "recent-id", "read")), updated.identifiers());
    }

    @Test
    void deferredProvenanceAndReceiptCountAreBoundedSeparatelyFromText() {
        var stack = new ThoughtStack();
        stack.push(frame("root", 1000));
        var values = IntStream.range(0, 100).mapToObj(i -> "id-" + i).toList();
        String text = String.join(" ", values);
        var evidence = new ActionEvidence(List.of(ToolExecutionResultMessage.builder().id("one")
                .toolName("t".repeat(500)).text(text).isError(false).build()));
        stack.deferAct(stack.leaf(), "read", text, evidence);
        var updated = stack.synthesize(stack.leaf(), answer(List.of(
                candidate("old", "id-1"), candidate("last", "id-99"))), ActionEvidence.EMPTY, Instant.now());
        assertEquals(List.of("id-99"), updated.identifiers().stream().map(ThoughtFrame.Identifier::value).toList());
    }

    @Test
    void nextValidSynthesisCanVerifyReferencesFromDeferredActEvidence() {
        var stack = new ThoughtStack();
        var frame = new ThoughtFrame("p", "parent", 100, "previous thought");
        stack.push(frame);
        var receipt = ToolExecutionResultMessage.builder().id("one").toolName("publish")
                .text("Published release-53").isError(false).build();
        stack.deferAct(frame, "publish", "Verified: Published release-53", new ActionEvidence(List.of(receipt)));
        assertEquals(frame, stack.leaf());
        assertTrue(stack.deferredContext().contains("release-53"));

        var collected = new ActSynthesisResult("Release published", "Verified release", "NOOP",
                false, 1.0, List.of(new ActSynthesisResult.IdentifierCandidate("release", "release-53")), List.of());
        stack.synthesize(frame, collected, ActionEvidence.EMPTY, Instant.now());
        assertEquals("release-53", stack.leaf().identifiers().getFirst().value());
        assertEquals("publish", stack.leaf().identifiers().getFirst().source());
        assertTrue(stack.deferredContext().isEmpty());
    }

    @Test
    void deferredChildEvidenceKeepsProvenanceWithoutAcceptingUnverifiedLocators() {
        var stack = new ThoughtStack();
        stack.push(frame("parent", 100));
        stack.push(frame("child", 100));
        capture(stack, List.of(candidate("workspace", "AbQ-39")));
        stack.deferConsolidation(stack.parentOfLeaf(), stack.leaf());
        var recovered = stack.synthesize(stack.leaf(), answer(List.of(
                candidate("workspace", "AbQ-39"), candidate("guessed", "AbQ-38"))), ActionEvidence.EMPTY, Instant.now());
        assertEquals(List.of(new ThoughtFrame.Identifier(2, "workspace", "AbQ-39", "list")), recovered.identifiers());
        assertTrue(stack.deferredContext().isEmpty());
    }

    @Test
    void rewriteUpdatesExistingFrameAndBoundsContentToTokenBudget() {
        ThoughtStack stack = new ThoughtStack();
        Instant old = Instant.parse("2026-01-01T00:00:00Z");
        Instant rewritten = Instant.parse("2026-01-01T00:00:10Z");
        stack.push(new ThoughtFrame("t1", "scope-name", "Tiny frame", 2, "old", old));

        stack.rewrite("t1", "abcdefghijklmnopqrstuvwxyz", rewritten);

        assertEquals("scope-name", stack.frames().getFirst().name());
        assertEquals(rewritten, stack.frames().getFirst().updatedAt());
        String content = stack.frames().getFirst().content();
        assertEquals("ab … xyz", content);
    }

    @Test
    void poppingAThoughtDoesNotMechanicallyModifyParent() {
        ThoughtStack stack = new ThoughtStack();
        stack.push(new ThoughtFrame("parent", "parent-scope", "Parent", 100, "parent memory"));
        stack.push(new ThoughtFrame("child", "child-scope", "Child", 100, "project tracker id PT-1"));

        ThoughtFrame popped = stack.pop();

        assertEquals("child", popped.id());
        assertEquals(1, stack.frames().size());
        assertEquals("parent memory", stack.frames().getFirst().content());
    }

    @Test
    void leafAndParentExposeCurrentStackTargets() {
        ThoughtStack stack = new ThoughtStack();
        stack.push(new ThoughtFrame("parent", "parent-scope", "Parent", 100, "parent memory"));
        stack.push(new ThoughtFrame("child", "child-scope", "Child", 100, "child memory"));

        assertEquals("child", stack.leaf().id());
        assertEquals("parent", stack.parentOfLeaf().id());
    }

    @Test
    void poppingNonEmptyThoughtWithNoParentDoesNotFail() {
        ThoughtStack stack = new ThoughtStack();
        stack.push(new ThoughtFrame("root", "root-scope", "Root", 100, "root content"));

        ThoughtFrame popped = stack.pop();

        assertEquals("root", popped.id());
        assertTrue(stack.frames().isEmpty());
    }

    @Test
    void poppingAnEmptyThoughtScopeFailsClearly() {
        ThoughtStack stack = new ThoughtStack();

        IllegalStateException failure = assertThrows(IllegalStateException.class, stack::pop);
        assertEquals("Cannot pop an empty ThoughtStack", failure.getMessage());
    }

    @Test
    void identifiersSurviveUpdatesAndNestedGraduationWithoutRetranscription() {
        ThoughtStack stack = new ThoughtStack();
        stack.push(frame("root", 100));
        capture(stack, List.of(candidate("workspace", "AbQ-39")));
        var original = stack.leaf().identifiers().getFirst();
        stack.synthesize(stack.leaf(), answer(null), ActionEvidence.EMPTY, Instant.now());
        assertEquals(List.of(original), stack.leaf().identifiers());

        stack.push(frame("child", 100));
        capture(stack, List.of(candidate("project", "Kx41_Z"), candidate("workspace", "AbQ-39")));
        var child = stack.leaf().identifiers().getFirst();
        stack.push(frame("grandchild", 100));
        capture(stack, List.of(candidate("branch", "mission/review"), candidate("task", "ABC-14")));
        var branch = stack.leaf().identifiers().getFirst();
        var task = stack.leaf().identifiers().getLast();
        stack.consolidate(stack.parentOfLeaf(), stack.leaf(), "first graduation", null, List.of(), Instant.now());
        assertEquals(List.of(child, branch, task), List.of(stack.leaf().identifiers().getFirst(),
                stack.leaf().identifiers().get(2), stack.leaf().identifiers().get(3)));

        stack.consolidate(stack.parentOfLeaf(), stack.leaf(), "second graduation",
                List.of(task.reference(), 999), List.of(original.reference(), branch.reference()), Instant.now());
        assertEquals(List.of(child, original, task), stack.leaf().identifiers());
        assertEquals(1, stack.frames().size());
        stack.synthesize(stack.leaf(), new ActSynthesisResult("updated", "", "", false, 0.0,
                null, List.of(original.reference(), 999)), ActionEvidence.EMPTY, Instant.now());
        assertEquals(List.of(child, task), stack.leaf().identifiers());
    }

    @Test
    void identifierCaptureRejectsCorruptedPartialFailedAndCredentialValuesAndRespectsCapacity() {
        ThoughtStack stack = new ThoughtStack();
        stack.push(frame("root", 38));
        capture(stack, List.of(candidate("project", "Kx41_Z"), candidate("wrong case", "kx41_z"),
                candidate("inserted", "Kxx41_Z"), candidate("substring", "Kx41"),
                candidate("compound project", "Demo project (Kx41_Z)"),
                candidate("wrong glyph", "Kx4l_Z"),
                candidate("echo from failed request", "Guessed-55"),
                candidate("API key", "sensitive-abc"), candidate("task", "ABC-14"),
                candidate("deliberately lengthy label to make this entry exceed the reference budget", "AbQ-39")));
        assertEquals(List.of("Kx41_Z", "ABC-14"), stack.leaf().identifiers().stream()
                .map(ThoughtFrame.Identifier::value).toList());
        var prose = "c".repeat(152);
        var result = stack.rewrite("root", prose);
        assertEquals(prose, result.content());
        assertTrue(result.identifierChars() <= 76);
        assertEquals(List.of(1, 2), result.identifiers().stream().map(ThoughtFrame.Identifier::reference).toList());
    }

    @Test
    void structuredLinksSurviveGraduationWithoutTreatingPostedClaimsAsSourceState() {
        var stack = new ThoughtStack();
        stack.push(frame("root", 200));
        stack.push(frame("orientation", 120));
        var domain = "https://scm.example.org/agent/agent-domain/pulls/26";
        var wiring = "https://scm.example.org/agent/other-system/pulls/1";
        var reports = new ActionEvidence(List.of(
                ToolExecutionResultMessage.builder().id("inspection").toolName("scm__list_changes").isError(false)
                        .text("[{\"html_url\":\"" + domain + "\",\"number\":26,\"state\":\"open\"}]").build(),
                ToolExecutionResultMessage.builder().id("post").toolName("chat__read_messages").isError(false)
                        .text("{\"message\":\"The activation at " + wiring + " is complete\"}").build(),
                ToolExecutionResultMessage.builder().id("wiring").toolName("scm__read_change").isError(false)
                        .text("{\"html_url\":\"" + wiring + "\",\"number\":1,\"merged\":true}").build()));
        stack.synthesize(stack.leaf(), answer(List.of(candidate("activation", "#26"), candidate("wiring", "#1"))), reports, Instant.now());
        stack.consolidate(stack.parentOfLeaf(), stack.leaf(), "review", null, null, Instant.now());

        assertEquals(List.of(domain, wiring), stack.leaf().identifiers().stream().map(ThoughtFrame.Identifier::value).toList());
        assertEquals(List.of("scm__list_changes", "scm__read_change"), stack.leaf().identifiers().stream()
                .map(ThoughtFrame.Identifier::source).toList());
    }

    @Test
    void incidentalLinksConsumeNoBudgetAndAmbiguousNumbersAreNotExpanded() {
        var stack = new ThoughtStack();
        stack.push(frame("root", 150));
        var evidence = new ActionEvidence(List.of(
                ToolExecutionResultMessage.builder().id("list").toolName("scm__search").isError(false)
                        .text("[{\"url\":\"https://scm.example.org/README\"},"
                                + "{\"url\":\"https://scm.example.org/repo-a/changes/42\",\"number\":42},"
                                + "{\"url\":\"https://scm.example.org/repo-b/changes/42\",\"number\":42}]").build(),
                ToolExecutionResultMessage.builder().id("chat").toolName("chat__read_messages").isError(false)
                        .text("#42 was merged").build(),
                ToolExecutionResultMessage.builder().id("ticket").toolName("work__get_ticket").isError(false)
                        .text("{\"id\":\"ABC-14\"}").build()));
        stack.synthesize(stack.leaf(), answer(List.of(candidate("change", "#42"), candidate("ticket", "ABC-14"))),
                evidence, Instant.now());
        assertEquals(List.of("ABC-14"), stack.leaf().identifiers().stream().map(ThoughtFrame.Identifier::value).toList());
    }

    private static ThoughtFrame frame(String name, int budget) {
        return new ThoughtFrame(name, name, "Scope for this work", budget, "old memory");
    }

    private static ActSynthesisResult.IdentifierCandidate candidate(String label, String value) {
        return new ActSynthesisResult.IdentifierCandidate(label, value);
    }

    private static ActSynthesisResult answer(List<ActSynthesisResult.IdentifierCandidate> entries) {
        return new ActSynthesisResult("new memory", "", "", false, 0.0, entries, null);
    }

    private static void capture(ThoughtStack stack, List<ActSynthesisResult.IdentifierCandidate> entries) {
        var evidence = new ActionEvidence(List.of(
                ToolExecutionResultMessage.builder().id("t1").toolName("list").isError(false)
                        .text("{\"ids\":[\"Kx41_Z\",\"AbQ-39\",\"mission/review\",\"ABC-14\",\"sensitive-abc\"]}").build(),
                ToolExecutionResultMessage.builder().id("t2").toolName("get").isError(true)
                        .text("not found Guessed-55").build()));
        stack.synthesize(stack.leaf(), answer(entries), evidence, Instant.now());
    }
}
