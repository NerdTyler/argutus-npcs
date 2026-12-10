package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
class CompanyNamingTest {
    @Test void companyAndCeoBothNamed(){ assertEquals("Zephyr Mining Partners — CEO Zephyr", CompanyNaming.display("Zephyr Mining Partners", "Zephyr")); }
    @Test void missingCeoDegradesToCompany(){ assertEquals("Zephyr Mining Partners", CompanyNaming.display("Zephyr Mining Partners", null)); assertEquals("Zephyr Mining Partners", CompanyNaming.display("Zephyr Mining Partners", "  ")); }
    @Test void missingCompanyDegradesToCeo(){ assertEquals("CEO Zephyr", CompanyNaming.display(null, "Zephyr")); assertEquals("CEO Zephyr", CompanyNaming.display("", "Zephyr")); }
    @Test void bothMissingNeverBlank(){ assertEquals("Unnamed company", CompanyNaming.display(null, null)); }
    @Test void namesTrimmed(){ assertEquals("A — CEO B", CompanyNaming.display(" A ", " B ")); }
}
