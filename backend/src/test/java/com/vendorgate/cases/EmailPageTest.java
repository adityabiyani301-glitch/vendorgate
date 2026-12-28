package com.vendorgate.cases;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** The email that reaches a real inbox is a page, and words from strange papers can be in it. */
class EmailPageTest {
    private static final String WEBSITE = "https://sentinel.example";

    private static long count(String part, String page) {
        return Pattern.compile(Pattern.quote(part)).matcher(page).results().count();
    }

    @Test
    void theIconIsOnTopAndTheWordsStayTheSame() {
        String page = InboxCopies.page("[Demo: this email was written for a@vendor.example]\n\nHello Asha Traders,\n\nWe need the following:\n\n  - A bank letter\n  - The tax certificate\n\n"
                + "Send it here:\n" + WEBSITE + "/respond/00ab12\n\nReference: VO-2026-0001\nThis is an automatic message.", WEBSITE);
        assertThat(page).containsSubsequence("<img src=\"" + WEBSITE + "/brand/sentinel-icon.png\" alt=\"Sentinel\"", "[Demo: ", ">Hello Asha Traders,</p>",
                "<li>A bank letter</li><li>The tax certificate</li></ul>", "Send it here:<br><a href=\"" + WEBSITE + "/respond/00ab12\"", ">" + WEBSITE + "/respond/00ab12</a></p>",
                "Reference: VO-2026-0001<br>This is an automatic message.</p>");
        assertThat(page).doesNotContain("\n");
    }

    @Test
    void nothingInTheWordsCanBecomePartOfThePage() {
        String page = InboxCopies.page("Hello <img src=x onerror=alert(1)> \"A\" & 'B',\n\n  - <a href=\"https://evil.example\">Pay here</a>\n  - https://evil.example/respond/00ab12\n\n"
                + "</p></div><script>alert(2)</script>\n" + WEBSITE + ".evil.example/respond/00ab12", WEBSITE);
        assertThat(count("<img", page)).as("only the icon").isEqualTo(1);
        assertThat(count("<a ", page)).as("no link that is not our own").isZero();
        assertThat(page).doesNotContain("<script").contains("Hello &lt;img src=x onerror=alert(1)&gt; &quot;A&quot; &amp; &#39;B&#39;,", "&lt;a href=&quot;https://evil.example&quot;&gt;Pay here&lt;/a&gt;");
    }

    /** Vendors write in many languages. */
    @Test
    void lettersOfOtherLanguagesStayAsTheyAre() {
        assertThat(InboxCopies.page("Hello गंगा ट्रेडर्स, Café Müller, 北京贸易有限公司,", WEBSITE)).contains("Hello गंगा ट्रेडर्स, Café Müller, 北京贸易有限公司,");
    }
}
