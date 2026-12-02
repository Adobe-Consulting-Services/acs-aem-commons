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

import com.adobe.acs.commons.redirects.filter.RedirectFilterMBean;
import com.adobe.acs.commons.redirects.models.RedirectRule;
import com.adobe.acs.commons.redirects.models.Redirects;
import com.adobe.acs.commons.redirects.models.SubstitutionElement;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.commons.lang3.StringUtils;
import org.apache.sling.api.SlingHttpServletRequest;
import org.apache.sling.api.SlingHttpServletResponse;
import org.apache.sling.api.resource.Resource;
import org.apache.sling.api.resource.ResourceResolver;
import org.apache.sling.api.servlets.SlingSafeMethodsServlet;
import org.apache.sling.commons.osgi.PropertiesUtil;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;
import org.osgi.service.component.annotations.ReferencePolicyOption;

import javax.servlet.Servlet;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static com.adobe.acs.commons.redirects.models.Configurations.REDIRECTS_RESOURCE_TYPE;

/**
 * Validates the rules of a redirect configuration and reports the rules whose target
 * page or asset no longer exists, e.g. because it was moved, renamed or deleted.
 * <p>
 * Only targets resolving to a repository path within the Request Paths of the Redirect Filter
 * OSGi configuration are checked. Targets with back-references (e.g. $1), absolute URLs and
 * other paths are reported as not checked.
 * The check runs with the permissions of the requesting user.
 */
@Component(service = Servlet.class, immediate = true, property = {
        "sling.servlet.label=ACS AEM Commons - Validate Redirects Servlet",
        "sling.servlet.methods=GET",
        "sling.servlet.extensions=json",
        "sling.servlet.selectors=validate",
        "sling.servlet.resourceTypes=" + REDIRECTS_RESOURCE_TYPE
})
public class ValidateRedirectMapServlet extends SlingSafeMethodsServlet {

    private static final long serialVersionUID = 1L;

    // property name and default of RedirectFilter.Config#paths
    static final String FILTER_PATHS_PROPERTY = "paths";
    static final List<String> DEFAULT_FILTER_PATHS = Collections.singletonList("/content");
    private static final String PATH_SEPARATOR = "/";
    private static final Pattern ABSOLUTE_URL = Pattern.compile("^(https?://|www\\.|//).*");

    private transient volatile List<String> filterPaths = DEFAULT_FILTER_PATHS;

    /**
     * Reads the Request Paths from the service properties of the configured Redirect Filter,
     * which avoids a dependency on the filter implementation.
     */
    @Reference(service = RedirectFilterMBean.class,
            cardinality = ReferenceCardinality.OPTIONAL,
            policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    protected void bindRedirectFilter(Map<String, Object> properties) {
        Object paths = properties.get(FILTER_PATHS_PROPERTY);
        filterPaths = paths == null ? DEFAULT_FILTER_PATHS
                : Arrays.stream(PropertiesUtil.toStringArray(paths, new String[0]))
                .filter(StringUtils::isNotEmpty)
                .collect(Collectors.toList());
    }

    @SuppressWarnings("squid:S1172") // signature required by OSGi DS to match bindRedirectFilter
    protected void unbindRedirectFilter(Map<String, Object> properties) {
        filterPaths = DEFAULT_FILTER_PATHS;
    }

    @Override
    protected void doGet(SlingHttpServletRequest request, SlingHttpServletResponse response) throws IOException {
        Resource configResource = request.getResource();
        String contextPrefix = configResource.getValueMap().get(Redirects.CFG_PROP_CONTEXT_PREFIX, "");
        int total = 0;
        int checked = 0;
        List<Map<String, Object>> broken = new ArrayList<>();
        for (Resource ruleResource : Redirects.readRedirects(configResource)) {
            RedirectRule rule = ruleResource.adaptTo(RedirectRule.class);
            if (rule == null) {
                continue;
            }
            total++;
            String path = getCheckablePath(rule, contextPrefix, filterPaths);
            if (path != null) {
                checked++;
                if (!exists(request.getResourceResolver(), path)) {
                    broken.add(toBrokenEntry(ruleResource, rule, path));
                }
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", total);
        result.put("checked", checked);
        result.put("notChecked", total - checked);
        result.put("broken", broken);

        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        new ObjectMapper().writeValue(response.getWriter(), result);
    }

    private static Map<String, Object> toBrokenEntry(Resource ruleResource, RedirectRule rule, String checkedPath) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("path", ruleResource.getPath());
        entry.put("source", rule.getSource());
        entry.put("target", rule.getTarget());
        entry.put("statusCode", rule.getStatusCode());
        entry.put("checkedPath", checkedPath);
        return entry;
    }

    /**
     * @param filterPaths the Request Paths of the Redirect Filter, no restriction if empty
     * @return the repository path the rule redirects to, or null if the target cannot be checked
     */
    static String getCheckablePath(RedirectRule rule, String contextPrefix, Collection<String> filterPaths) {
        String target = rule.getTarget();
        boolean hasBackReference = Arrays.stream(SubstitutionElement.parse(target))
                .anyMatch(SubstitutionElement.BackReferenceElement.class::isInstance);
        if (hasBackReference || ABSOLUTE_URL.matcher(target).matches()) {
            return null;
        }

        // same rules as RedirectFilter#createFullPath
        String path = target;
        if (!rule.getContextPrefixIgnored() && StringUtils.isNotEmpty(contextPrefix) && !path.startsWith(contextPrefix)) {
            path = contextPrefix + path;
        }
        path = StringUtils.substringBefore(StringUtils.substringBefore(path, "#"), "?");
        if (!path.startsWith(PATH_SEPARATOR)) {
            return null;
        }
        String checkedPath = path;
        boolean withinFilterPaths = filterPaths.isEmpty() || filterPaths.stream()
                .anyMatch(p -> p.equals(PATH_SEPARATOR) || checkedPath.equals(p) || checkedPath.startsWith(p + PATH_SEPARATOR));
        return withinFilterPaths ? path : null;
    }

    /**
     * @return whether the path exists, either as is or after removing selectors and extension
     */
    static boolean exists(ResourceResolver resolver, String path) {
        if (resolver.getResource(path) != null) {
            return true;
        }
        int lastSlash = path.lastIndexOf('/');
        int dot = path.indexOf('.', lastSlash);
        return dot > lastSlash + 1 && resolver.getResource(path.substring(0, dot)) != null;
    }
}
