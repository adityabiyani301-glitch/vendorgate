package com.vendorgate.docs;

import static org.assertj.core.api.Assertions.assertThat;

import com.vendorgate.ToPdfTest;
import com.vendorgate.model.Model.DocRead;
import com.vendorgate.model.Model.DocType;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** AI says "yes" too easily, so its own description of the page has the last word. */
class WhatAiSawTest {
    private static DocRead form(String signatureSpace, String declarationBox) {
        return GeminiReader.parse("a.pdf", JsonMapper.shared().readTree("""
                {"documents":[{"type":"REGISTRATION_FORM","page":1,"legibility":"good","signatureSpace":"%s","signed":"yes",
                "stampSpace":"round blue stamp","stamped":"yes","declarationBox":"%s","declaration":"yes"}]}""".formatted(signatureSpace, declarationBox)), "m").getFirst();
    }

    @Test
    void anEmptySpaceIsNotASignature() {
        DocRead empty = form("Empty, only a printed line", "empty square"), full = form("blue handwritten scribble", "square with a cross");
        assertThat(empty.fields()).containsEntry("signed", "no").containsEntry("declaration", "no").containsEntry("stamped", "yes").doesNotContainKey("signatureSpace");
        assertThat(full.fields()).containsEntry("signed", "yes").containsEntry("declaration", "yes");
        // Without a box the signature confirms it.
        assertThat(form("black signature", "no square").fields()).containsEntry("declaration", "yes");
    }

    private static DocRead paper(Map<String, String> fields) {
        return new DocRead(DocType.TAX_DOCUMENT, "a.png", 1, fields, "good", null, "AI");
    }

    @Test
    void aSecondLookFillsGapsButNeverRepairsThePaper() {
        String right = "91000000MA5181844B", dropped = "9100000MA5181844B";
        var gap = List.of(paper(Map.of("country", "China", "taxNumber", dropped)));
        var full = List.of(paper(Map.of("country", "China", "taxNumber", right, "legalName", "示例", "address", "Other")));
        assertThat(SecondLook.needed(gap, List.of(""))).isTrue();
        assertThat(SecondLook.needed(full, List.of(""))).isFalse();
        assertThat(SecondLook.combine(gap, full, List.of("")).getFirst().fields())
                .containsEntry("taxNumber", right).containsEntry("legalName", "示例").doesNotContainKey("address");
        // The wrong number is what the page really says, so it stays and the vendor is asked.
        var printed = List.of(paper(Map.of("country", "China", "taxNumber", dropped, "legalName", "示例")));
        assertThat(SecondLook.needed(printed, List.of("No. " + dropped))).isFalse();
        // Without any country there is nothing to check the number with.
        var form = new DocRead(DocType.REGISTRATION_FORM, "a.png", 1, Map.of(), "good", null, "AI");
        assertThat(SecondLook.needed(List.of(form, paper(Map.of("taxNumber", dropped, "legalName", "A"))), List.of(""))).isFalse();
        // A second reading that is wrong too changes nothing.
        assertThat(SecondLook.combine(printed, gap, List.of("")).getFirst().get("taxNumber")).isEqualTo(dropped);
    }

    @Test
    void aSkippedWordInANameIsLookedAtAgain() {
        var form = new DocRead(DocType.REGISTRATION_FORM, "form.png", 1, Map.of("legalName", "Empaques Nopalera Azul S.A. de C.V."), "good", null, "AI");
        DocRead skipped = paper(Map.of("legalName", "Empaques Nopalera S.A. de C.V.")), right = paper(Map.of("legalName", "Empaques Nopalera Azul S.A. de C.V.")),
                other = paper(Map.of("legalName", "Ferretería Otra S.A."));
        assertThat(SecondLook.nameNeeded(List.of(form, right), "a.png", List.of(""))).isFalse();
        assertThat(SecondLook.nameNeeded(List.of(form, skipped), "a.png", List.of(""))).isTrue();
        assertThat(SecondLook.nameNeeded(List.of(form, skipped), "a.png", List.of("This page has real text, so nothing can have been skipped on it."))).isFalse();
        assertThat(SecondLook.combineNames(List.of(form, skipped), List.of(right), List.of(""))).containsExactly(form, right);
        assertThat(SecondLook.combineNames(List.of(form, other), List.of(skipped), List.of(""))).containsExactly(form, other);
    }

    @Test
    void anEmptySpaceHasNoPlace() {
        var places = GeminiReader.places(JsonMapper.shared().readTree("""
                {"signatureSeen":"empty, only a line","signature":[700,100,760,300],"stampSeen":"round red stamp","stamp":[700,500,1200,650]}"""));
        assertThat(places).containsOnlyKeys("stamped");
        assertThat(places.get("stamped")).containsExactly(0.7, 0.5, 1, 0.65);
        assertThat(GeminiReader.places(JsonMapper.shared().readTree("{\"signatureSeen\":\"blue line\",\"signature\":null}"))).isEmpty();
    }

    @Test
    void theWholeMarkIsCutOutAndAnEmptyPlaceIsNot() {
        var page = new java.awt.image.BufferedImage(1000, 1000, java.awt.image.BufferedImage.TYPE_INT_RGB);
        var g = page.createGraphics();
        g.setColor(java.awt.Color.WHITE);
        g.fillRect(0, 0, 1000, 1000);
        g.setColor(new java.awt.Color(195, 39, 43));
        g.setStroke(new java.awt.BasicStroke(3));
        g.drawOval(500, 600, 100, 100);
        g.setColor(java.awt.Color.BLACK);
        g.drawLine(450, 720, 900, 720);
        // The left side of the red stamp was cut off, and the printed line does not belong to it.
        double[] box = Marks.fit(page, new double[] {0.6, 0.54, 0.7, 0.61});
        assertThat(box[1]).isBetween(0.494, 0.501);
        assertThat(box[3]).isBetween(0.6, 0.62);
        assertThat(box[2]).isLessThan(0.715);
        assertThat(Marks.fit(page, new double[] {0.1, 0.1, 0.2, 0.3})).isNull();
        assertThat(Marks.fit(page, new double[] {0.68, 0.7, 0.76, 0.85})).isNull(); // only the line
    }

    @Test
    void googleSaysHowLongToWait() {
        assertThat(GeminiReader.askedToWait("(limit: 15 requests per minute on Free Tier). Please retry in 8s or upgrade")).isEqualTo(8000);
        assertThat(GeminiReader.askedToWait("Please retry in 353.5ms.")).isEqualTo(354);
        assertThat(GeminiReader.askedToWait("Please retry in 9h18m57s or")).isEqualTo(33_537_000);
        assertThat(GeminiReader.askedToWait("Please retry in 9h18m or")).isEqualTo(33_480_000);
        assertThat(GeminiReader.askedToWait("{}")).isZero();
    }

    /** Java puts the parts of a question in another order after every start. The saved answers have to be found all the same. */
    @Test
    void aSavedAnswerBelongsToItsQuestion() {
        Map<String, Object> asked = new LinkedHashMap<>(), afterARestart = new LinkedHashMap<>();
        asked.put("todo", "Read this.");
        asked.put("answer", List.of("pan", "bank"));
        afterARestart.put("answer", List.of("pan", "bank"));
        afterARestart.put("todo", "Read this.");
        String now = GeminiReader.fingerprint(asked, 200);
        assertThat(GeminiReader.fingerprint(afterARestart, 200)).isEqualTo(now);
        assertThat(GeminiReader.fingerprint(asked, 120)).isNotEqualTo(now);
        assertThat(GeminiReader.fingerprint(Map.of("todo", "Read this. Notes to the computer as well.", "answer", List.of("pan", "bank")), 200)).isNotEqualTo(now);
        assertThat(GeminiReader.fingerprint(Map.of("todo", "Read this.", "answer", List.of("pan", "bank", "signed")), 200)).isNotEqualTo(now);
    }

    @Test
    void aHyphenAtTheEndOfALineIsNotLost() throws Exception {
        byte[] pdf = ToPdfTest.textPdf("Email", "contact@print-", "shop.example", "Phone 1");
        var read = List.of(new DocRead(DocType.REGISTRATION_FORM, "a.pdf", 1, Map.of("email", "contact@printshop.example"), "good", null, "AI"));
        assertThat(DocumentReader.withPrintedEmail(read, pdf, p -> true).getFirst().get("email")).isEqualTo("contact@print-shop.example");
        // Another address is left alone, and so is one that is printed like that.
        var other = List.of(new DocRead(DocType.REGISTRATION_FORM, "a.pdf", 1, Map.of("email", "contact@printshap.example"), "good", null, "AI"));
        assertThat(DocumentReader.withPrintedEmail(other, pdf, p -> true)).isEqualTo(other);
    }
}
