import java.io.File;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.multipdf.PDFMergerUtility;

/** Joins PDF files: target part part ; target part part ; */
public class Join {
    public static void main(String[] a) throws Exception {
        for (int i = 0; i < a.length; i++) {
            PDFMergerUtility m = new PDFMergerUtility();
            m.setDestinationFileName(a[i++]);
            while (!a[i].equals(";")) m.addSource(new File(a[i++]));
            m.mergeDocuments(IOUtils.createMemoryOnlyStreamCache());
        }
    }
}
