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
package com.adobe.acs.commons.mcp.model;

import org.junit.Test;
import org.apache.sling.api.SlingHttpServletRequest;
import org.apache.sling.api.resource.Resource;
import org.apache.commons.lang3.reflect.FieldUtils;
import org.apache.sling.api.wrappers.ValueMapDecorator;
import java.util.Collections;
import java.util.Arrays;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;


public class ReportPageTest {
    @Test
    public void slicesAndClampsPages() throws Exception {
        GenericReport report = new GenericReport();
        for (int i = 0; i < 205; i++) {
            report.getRows().add(new ValueMapDecorator(Collections.singletonMap("row", i)));
        }
        SlingHttpServletRequest request = mock(SlingHttpServletRequest.class);
        Resource resource = mock(Resource.class);
        when(request.getResource()).thenReturn(resource);
        when(resource.adaptTo(GenericReport.class)).thenReturn(report);
        when(request.getParameter("page")).thenReturn("1");
        when(request.getRequestURI()).thenReturn("/report.html");
        ReportPage model = new ReportPage();
        FieldUtils.writeField(model, "request", request, true);
        model.init();
        assertEquals(100, model.getRows().size());
        assertEquals(100, model.getRows().get(0).get("row"));
        assertEquals(101, model.getFirstRow());
        assertEquals(200, model.getLastRow());
        assertTrue(model.isHasPrevious());
        assertTrue(model.isHasNext());
        assertEquals("/report.html?page=2&pageSize=100", model.getNextUrl());
        for (String value : new String[]{"2147483647", "2147483648", "9999999999999999", "9223372036854775807"}) {
            when(request.getParameter("page")).thenReturn(value);
            model.init();
            assertEquals(3, model.getPageNumber());
            assertEquals(5, model.getRows().size());
            assertEquals(201, model.getFirstRow());
            assertEquals(205, model.getLastRow());
            assertFalse(model.isHasNext());
            assertEquals("/report.html?page=1&pageSize=100", model.getPreviousUrl());
        }
        assertEquals(205, report.getRows().size());
        report.getRows().clear();
        model.init();
        assertEquals(1, model.getPageCount());
        assertEquals(0, model.getFirstRow());
        assertEquals(0, model.getLastRow());
        assertTrue(model.getRows().isEmpty());
    }

    @Test
    public void showsSlidingFivePageWindow() throws Exception {
        GenericReport report = new GenericReport();
        for (int i = 0; i < 1000; i++) {
            report.getRows().add(new ValueMapDecorator(Collections.emptyMap()));
        }
        SlingHttpServletRequest request = mock(SlingHttpServletRequest.class);
        Resource resource = mock(Resource.class);
        when(request.getResource()).thenReturn(resource);
        when(resource.adaptTo(GenericReport.class)).thenReturn(report);
        when(request.getRequestURI()).thenReturn("/report.html");
        ReportPage model = new ReportPage();
        FieldUtils.writeField(model, "request", request, true);
        for (int page : new int[] {0, 4, 9}) {
            when(request.getParameter("page")).thenReturn(String.valueOf(page));
            model.init();
            assertEquals(5, model.getPageLinks().size());
            assertEquals(page == 0 ? 1 : page == 4 ? 3 : 6, model.getPageLinks().get(0).get("number"));
            assertEquals(1, model.getPageLinks().stream().filter(link -> Boolean.TRUE.equals(link.get("current"))).count());
        }
        when(request.getParameter("pageSize")).thenReturn("33");
        model.init();
        assertEquals(100, model.getPageSize());
        assertEquals(Arrays.asList(25, 50, 75, 100), model.getPageSizes());
        report.getRows().clear();
        model.init();
        assertEquals(1, model.getPageLinks().size());
        assertEquals(true, model.getPageLinks().get(0).get("current"));
    }

    @Test
    public void clampsPageNumbersWithinTheIntegerRange() {
        for (String value : new String[]{null, "", "invalid", "1.5", "-1", "-2147483649", "-9223372036854775808"}) {
            assertEquals(0, ReportPage.parsePage(value));
        }
        assertEquals(0, ReportPage.parsePage("0"));
        assertEquals(2, ReportPage.parsePage("2"));
        assertEquals(Integer.MAX_VALUE, ReportPage.parsePage("2147483647"));
        assertEquals(Integer.MAX_VALUE, ReportPage.parsePage("2147483648"));
        assertEquals(Integer.MAX_VALUE, ReportPage.parsePage("9999999999999999"));
        assertEquals(Integer.MAX_VALUE, ReportPage.parsePage("9223372036854775807"));
        // Values outside even Long's range remain invalid input.
        assertEquals(0, ReportPage.parsePage("9223372036854775808"));
        assertEquals(0, ReportPage.parsePage("-9223372036854775809"));
    }

    @Test
    public void onlyAcceptsSupportedPageSizes() {
        for (int size : new int[]{25, 50, 75, 100}) {
            assertEquals(size, ReportPage.parsePageSize(String.valueOf(size)));
        }
        for (String value : new String[]{null, "", "invalid", "25.0", "-1", "0", "1", "24", "26", "33",
                "49", "51", "74", "76", "99", "101", "500", "501", "2147483648", "9223372036854775807", "9223372036854775808"}) {
            assertEquals("Unsupported size: " + value, 100, ReportPage.parsePageSize(value));
        }
    }

    @Test
    public void supportedPageSizesControlRowsAndNavigationForBothReportFormats() throws Exception {
        for (boolean blob : new boolean[]{false, true}) {
            AbstractReport report = blob ? new GenericBlobReport() : new GenericReport();
            report.getColumns().add("ROW");
            report.setName("Test report");
            for (int i = 0; i < 5000; i++) {
                report.getRows().add(new ValueMapDecorator(Collections.singletonMap("ROW", i)));
            }
            SlingHttpServletRequest request = mock(SlingHttpServletRequest.class);
            Resource resource = mock(Resource.class);
            when(request.getResource()).thenReturn(resource);
            when(request.getRequestURI()).thenReturn("/report.html");
            when(resource.isResourceType(GenericBlobReport.BLOB_REPORT_RESOURCE_TYPE)).thenReturn(blob);
            if (blob) { when(resource.adaptTo(GenericBlobReport.class)).thenReturn((GenericBlobReport) report); }
            else { when(resource.adaptTo(GenericReport.class)).thenReturn((GenericReport) report); }
            ReportPage model = new ReportPage();
            FieldUtils.writeField(model, "request", request, true);
            for (int size : new int[]{25, 50, 75, 100}) {
                when(request.getParameter("pageSize")).thenReturn(String.valueOf(size));
                when(request.getParameter("page")).thenReturn("1");
                model.init();
                assertEquals(size, model.getRows().size());
                assertEquals(size, model.getRows().get(0).get("ROW"));
                assertEquals(size + 1, model.getFirstRow());
                assertEquals(size * 2, model.getLastRow());
                assertEquals(5000, model.getTotalRows());
                assertEquals("Test report", model.getName());
                assertEquals(Arrays.asList("ROW"), model.getColumns());
                assertEquals(Arrays.asList("Row"), model.getColumnNames());
                assertEquals("/report.html?page=0&pageSize=" + size, model.getPreviousUrl());
                assertEquals("/report.html?page=2&pageSize=" + size, model.getNextUrl());
                assertEquals(Arrays.asList(25, 50, 75, 100), model.getPageSizes());
            }
        }
    }

    @Test(expected = IllegalStateException.class)
    public void rejectsUnreadableReport() throws Exception {
        SlingHttpServletRequest request = mock(SlingHttpServletRequest.class);
        when(request.getResource()).thenReturn(mock(Resource.class));
        ReportPage model = new ReportPage();
        FieldUtils.writeField(model, "request", request, true);
        model.init();
    }
}
