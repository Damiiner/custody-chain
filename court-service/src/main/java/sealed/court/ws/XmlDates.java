package sealed.court.ws;

import javax.xml.datatype.DatatypeConfigurationException;
import javax.xml.datatype.DatatypeConstants;
import javax.xml.datatype.DatatypeFactory;
import javax.xml.datatype.XMLGregorianCalendar;
import java.time.LocalDate;

/** Conversion between xs:date (XMLGregorianCalendar) and LocalDate. */
public final class XmlDates {

    private static final DatatypeFactory FACTORY;

    static {
        try {
            FACTORY = DatatypeFactory.newInstance();
        } catch (DatatypeConfigurationException e) {
            throw new IllegalStateException(e);
        }
    }

    private XmlDates() {
    }

    public static LocalDate toLocalDate(XMLGregorianCalendar xml) {
        return LocalDate.of(xml.getYear(), xml.getMonth(), xml.getDay());
    }

    public static XMLGregorianCalendar toXml(LocalDate date) {
        return FACTORY.newXMLGregorianCalendarDate(date.getYear(), date.getMonthValue(), date.getDayOfMonth(),
                DatatypeConstants.FIELD_UNDEFINED);
    }
}
