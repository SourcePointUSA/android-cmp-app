package com.sourcepoint.cmplibrary.model;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.sourcepoint.cmplibrary.data.network.model.optimized.ConsentStatus;
import com.sourcepoint.cmplibrary.data.network.model.optimized.GoogleConsentMode;
import com.sourcepoint.cmplibrary.model.exposed.GDPRConsent;
import com.sourcepoint.cmplibrary.model.exposed.GDPRPurposeGrants;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import kotlinx.serialization.json.JsonObject;

import org.junit.Test;

/**
 * Guards the compatibility of the consent interfaces for Java clients: a class that implements them against the
 * members they had in the first release must keep compiling when members are added with default getters.
 * This only compiles when the module is built with `-Xjvm-default=all-compatibility`.
 */
public class JavaConsentImplementorTest {

    /** Implements only the members GDPRConsent had before expirationDate and the accepted lists were added. */
    private static class LegacyGdprConsent implements GDPRConsent {
        private String euconsent = "";
        private Map<String, ?> tcData = Collections.emptyMap();
        private Map<String, GDPRPurposeGrants> grants = Collections.emptyMap();

        @Override public String getUuid() { return null; }
        @Override public String getDateCreated() { return null; }
        @Override public String getEuconsent() { return euconsent; }
        @Override public void setEuconsent(String value) { euconsent = value; }
        @SuppressWarnings("unchecked")
        @Override public Map<String, Object> getTcData() { return (Map<String, Object>) tcData; }
        @Override public void setTcData(Map<String, ?> value) { tcData = value; }
        @Override public Map<String, GDPRPurposeGrants> getGrants() { return grants; }
        @Override public void setGrants(Map<String, GDPRPurposeGrants> value) { grants = value; }
        @Override public List<String> getAcceptedCategories() { return null; }
        @Override public boolean getApplies() { return true; }
        @Override public JsonObject getWebConsentPayload() { return null; }
        @Override public ConsentStatus getConsentStatus() { return null; }
        @Override public GoogleConsentMode getGoogleConsentMode() { return null; }
        @Override public void setGoogleConsentMode(GoogleConsentMode value) { }
    }

    @Test
    public void legacyImplementorGetsDefaultsForNewMembers() {
        GDPRConsent consent = new LegacyGdprConsent();
        assertNull(consent.getExpirationDate());
        assertTrue(consent.getAcceptedVendors().isEmpty());
        assertTrue(consent.getAcceptedLegIntVendors().isEmpty());
        assertTrue(consent.getAcceptedLegIntCategories().isEmpty());
        assertTrue(consent.getAcceptedSpecialFeatures().isEmpty());
        assertEquals("", consent.getEuconsent());
    }
}
