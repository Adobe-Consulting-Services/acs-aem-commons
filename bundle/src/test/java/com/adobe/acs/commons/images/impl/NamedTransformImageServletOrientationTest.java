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

package com.adobe.acs.commons.images.impl;

import static org.junit.Assert.assertEquals;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import javax.imageio.ImageIO;

import org.apache.sling.commons.mime.MimeTypeService;
import org.apache.sling.testing.mock.sling.ResourceResolverType;
import org.apache.sling.testing.mock.sling.servlet.MockRequestPathInfo;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;

import com.adobe.acs.commons.images.NamedImageTransformer;
import com.adobe.acs.commons.testing.PrivateAccessor;
import com.day.cq.dam.api.Asset;

import io.wcm.testing.mock.aem.junit.AemContext;

public class NamedTransformImageServletOrientationTest {

    private static final String ASSET_PATH = "/content/dam/rotated.jpg";

    @Rule
    public final AemContext context = new AemContext(ResourceResolverType.JCR_MOCK);

    private final NamedTransformImageServlet servlet = new NamedTransformImageServlet();

    @Before
    public void setUp() throws Exception {
        final Map<Object, Object> props = new HashMap<>();
        props.put(NamedImageTransformer.PROP_NAME, "feature");
        servlet.bindNamedImageTransformers(new FeaturedNamedImageTransformer(), props);
        PrivateAccessor.setField(servlet, "mimeTypeService", context.getService(MimeTypeService.class));

        // Original binary is stored rotated (300x200) with EXIF orientation 6 (rotate 90 CW to display upright)
        final Asset asset = context.create().asset(ASSET_PATH, 300, 200, "image/jpeg",
                Collections.singletonMap("tiff:Orientation", "6"));
        // DAM generates web renditions already upright
        context.create().assetRendition(asset, "cq5dam.web.1280.1280.jpeg", 200, 300, "image/jpeg");

        context.currentResource(ASSET_PATH);
        final MockRequestPathInfo pathInfo = (MockRequestPathInfo) context.request().getRequestPathInfo();
        pathInfo.setSelectorString("transform");
        pathInfo.setExtension("jpg");
        pathInfo.setSuffix("/feature/image.png");
    }

    @Test
    public void testDoGet_orientationCorrectedRenditionIsNotRotatedAgain() throws Exception {
        servlet.activate(Collections.emptyMap());

        assertPortrait(render());
    }

    @Test
    public void testDoGet_originalIsRotatedPerOrientationMetadata() throws Exception {
        servlet.activate(Collections.singletonMap("prop.asset-rendition-picker-regex", "^no-match$"));

        assertPortrait(render());
    }

    private BufferedImage render() throws Exception {
        servlet.doGet(context.request(), context.response());
        assertEquals(200, context.response().getStatus());
        return ImageIO.read(new ByteArrayInputStream(context.response().getOutput()));
    }

    private static void assertPortrait(BufferedImage image) {
        assertEquals(200, image.getWidth());
        assertEquals(300, image.getHeight());
    }
}
