package us.nusun.tack.framework.routine;

import java.util.List;

record ActSynthesisResult(
        String content,
        String summary,
        String outcome,
        boolean durableProgress,
        double confidence,
        List<IdentifierCandidate> identifiers,
        List<Integer> invalidateIdentifiers
) {
    record IdentifierCandidate(String label, String value) {}
}
