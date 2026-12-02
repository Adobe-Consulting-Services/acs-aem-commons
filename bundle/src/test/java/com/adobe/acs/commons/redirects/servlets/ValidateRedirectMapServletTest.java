/*
 * ACS AEM Commons
 *
 * Copyright (C) 2013 - 2023 Adobe
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.adobe.acs.commons.redirects.servlets;

import com.adobe.acs.commons.redirects.RedirectResourceBuilder;
import com.adobe.acs.commons.redirects.filter.RedirectFilterMBean;
import com.adobe.acs.commons.redirects.models.Redirects;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.sling.api.resource.PersistenceException;
import org.apache.sling.api.resource.ModifiableValueMap;
import org.apache.sling.testing.mock.sling.ResourceResolverType;
import org.apache.sling.testing.mock.sling.junit.SlingContext;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.osgi.framework.ServiceRegistration;

import java.io.IOException;
import java.util.Collections;
import java.util.Hashtable;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;

public class ValidateRedirectMapServletTest {
    @Rule
    public SlingContext context = new SlingContext(ResourceResolverType.RESOURCERESOLVER_MOCK);

    private static final String CONFIG_PATH = "/conf/my-site/settings/redirects";

    @Before
    public void setUp() {
        context.create().resource("/content/my-site/en/page");
        context.create().resource("/content/dam/my-site/image.jpg");
    }

    private void addRule(String source, String target) throws PersistenceException {
        new RedirectResourceBuilder(context, CONFIG_PATH)
                .setSource(source)
                .setTarget(target)
                .setStatusCode(301)
                .build();
    }

    private JsonNode validate() throws IOException {
        return validate(new ValidateRedirectMapServlet());
    }

    private JsonNode validate(ValidateRedirectMapServlet servlet) throws IOException {
        context.currentResource(CONFIG_PATH);
        servlet.doGet(context.request(), context.response());
        assertEquals("application/json", context.response().getContentType().split(";")[0]);
        return new ObjectMapper().readTree(context.response().getOutputAsString());
    }

    private void assertRulePath(JsonNode broken) {
        String path = broken.get("path").asText();
        assertTrue(path.startsWith(CONFIG_PATH + "/"));
        assertEquals(broken.get("source").asText(),
                context.resourceResolver().getResource(path).getValueMap().get("source", String.class));
    }

    @Test
    public void testReportsMissingPageAndAssetTargets() throws IOException {
        addRule("/content/my-site/en/old-page", "/content/my-site/en/page");
        addRule("/content/my-site/en/page.html", "/content/my-site/en/page.html?a=b#top");
        addRule("/content/dam/my-site/old.jpg", "/content/dam/my-site/image.jpg");
        addRule("/content/my-site/en/moved", "/content/my-site/en/moved-page.html");
        addRule("/content/dam/my-site/renamed.jpg", "/content/dam/my-site/renamed-image.jpg");

        JsonNode result = validate();

        assertEquals(5, result.get("total").asInt());
        assertEquals(5, result.get("checked").asInt());
        assertEquals(0, result.get("notChecked").asInt());
        assertEquals(2, result.get("broken").size());
        JsonNode broken = result.get("broken").get(0);
        assertEquals("/content/my-site/en/moved", broken.get("source").asText());
        assertEquals("/content/my-site/en/moved-page.html", broken.get("target").asText());
        assertEquals(301, broken.get("statusCode").asInt());
        assertEquals("/content/my-site/en/moved-page.html", broken.get("checkedPath").asText());
        assertRulePath(broken);
        assertEquals("/content/dam/my-site/renamed.jpg", result.get("broken").get(1).get("source").asText());
    }

    @Test
    public void testSkipsTargetsThatCannotBeChecked() throws IOException {
        addRule("/content/my-site/en/a/(.*)", "/content/my-site/en/missing/$1");
        addRule("/content/my-site/en/b", "https://www.example.com/missing");
        addRule("/content/my-site/en/c", "//www.example.com/missing");
        addRule("/content/my-site/en/d", "/en/missing");

        JsonNode result = validate();

        assertEquals(4, result.get("total").asInt());
        assertEquals(0, result.get("checked").asInt());
        assertEquals(4, result.get("notChecked").asInt());
        assertEquals(0, result.get("broken").size());
    }

    @Test
    public void testAppliesContextPrefix() throws IOException {
        addRule("/en/old-page", "/en/page");
        addRule("/en/moved", "/en/missing");
        addRule("/en/full-path", "/content/my-site/en/missing-too");
        new RedirectResourceBuilder(context, CONFIG_PATH)
                .setSource("/en/ignored-prefix")
                .setTarget("/en/missing")
                .setStatusCode(302)
                .setContextPrefixIgnored(true)
                .build();
        context.resourceResolver().getResource(CONFIG_PATH).adaptTo(ModifiableValueMap.class)
                .put(Redirects.CFG_PROP_CONTEXT_PREFIX, "/content/my-site");

        JsonNode result = validate();

        assertEquals(3, result.get("checked").asInt());
        assertEquals(1, result.get("notChecked").asInt());
        assertEquals(2, result.get("broken").size());
        assertEquals("/content/my-site/en/missing", result.get("broken").get(0).get("checkedPath").asText());
        assertEquals("/content/my-site/en/missing-too", result.get("broken").get(1).get("checkedPath").asText());
    }

    @Test
    public void testValidatesShardedRules() throws IOException {
        new RedirectResourceBuilder(context, CONFIG_PATH, true)
                .setSource("/content/my-site/en/sharded")
                .setTarget("/content/my-site/en/missing")
                .setStatusCode(301)
                .build();

        JsonNode result = validate();

        assertEquals(1, result.get("total").asInt());
        assertEquals(1, result.get("broken").size());
        assertEquals("/content/my-site/en/sharded", result.get("broken").get(0).get("source").asText());
        assertRulePath(result.get("broken").get(0));
    }

    @Test
    public void testChecksTargetsWithinConfiguredFilterPaths() throws IOException {
        context.registerService(RedirectFilterMBean.class, mock(RedirectFilterMBean.class),
                "paths", new String[]{"/content/dam", "/var/my-site"});
        addRule("/content/my-site/en/a", "/content/my-site/en/missing");
        addRule("/content/my-site/en/b", "/content/dam/my-site/missing.jpg");
        addRule("/content/my-site/en/c", "/var/my-site/missing");

        JsonNode result = validate(context.registerInjectActivateService(new ValidateRedirectMapServlet()));

        assertEquals(2, result.get("checked").asInt());
        assertEquals(1, result.get("notChecked").asInt());
        assertEquals("/content/dam/my-site/missing.jpg", result.get("broken").get(0).get("checkedPath").asText());
        assertEquals("/var/my-site/missing", result.get("broken").get(1).get("checkedPath").asText());
    }

    @Test
    public void testChecksAllRepositoryPathsWithoutFilterPathRestriction() throws IOException {
        context.registerService(RedirectFilterMBean.class, mock(RedirectFilterMBean.class),
                "paths", new String[]{""});
        addRule("/content/my-site/en/a", "/en/missing");
        addRule("/content/my-site/en/b", "https://www.example.com/missing");
        addRule("/content/my-site/en/c", "relative/missing");

        JsonNode result = validate(context.registerInjectActivateService(new ValidateRedirectMapServlet()));

        assertEquals(1, result.get("checked").asInt());
        assertEquals("/en/missing", result.get("broken").get(0).get("checkedPath").asText());
    }

    @Test
    public void testUsesFilterDefaultWhenPathsAreNotConfigured() throws IOException {
        context.registerService(RedirectFilterMBean.class, mock(RedirectFilterMBean.class));
        addRule("/content/my-site/en/a", "/content/my-site/en/missing");
        addRule("/content/my-site/en/b", "/var/my-site/missing");

        JsonNode result = validate(context.registerInjectActivateService(new ValidateRedirectMapServlet()));

        assertEquals(1, result.get("checked").asInt());
        assertEquals("/content/my-site/en/missing", result.get("broken").get(0).get("checkedPath").asText());
    }

    @Test
    public void testRevertsToFilterDefaultWhenFilterIsRemoved() throws IOException {
        ServiceRegistration<RedirectFilterMBean> filter = context.bundleContext().registerService(
                RedirectFilterMBean.class, mock(RedirectFilterMBean.class),
                new Hashtable<>(Collections.singletonMap("paths", new String[]{"/"})));
        addRule("/content/my-site/en/a", "/var/my-site/missing");
        ValidateRedirectMapServlet servlet = context.registerInjectActivateService(new ValidateRedirectMapServlet());

        assertEquals(1, validate(servlet).get("checked").asInt());

        filter.unregister();
        context.response().resetBuffer();

        assertEquals(0, validate(servlet).get("checked").asInt());
    }
}
