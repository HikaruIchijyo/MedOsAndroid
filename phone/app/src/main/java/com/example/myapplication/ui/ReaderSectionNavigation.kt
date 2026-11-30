package com.example.myapplication.ui

data class ReaderSection(val anchorId: String, val title: String)

/** Shared with the DOM tracker; searching cached positions never forces browser layout. */
internal fun readerSectionIndexJavascript(): String = """
    function sectionIndexAt(sections, scrollTop) {
        if (!sections.length) return -1;
        var low = 0, high = sections.length - 1, result = 0;
        while (low <= high) {
            var middle = (low + high) >>> 1;
            if (sections[middle].top <= scrollTop + 32) {
                result = middle;
                low = middle + 1;
            } else high = middle - 1;
        }
        return result;
    }
""".trimIndent()

internal fun readerSectionTrackingJavascript(): String = """
    ${readerSectionIndexJavascript()}
    var readerSections = [], sectionFrame = 0, lastSectionId = null;
    function reportReaderSection() {
        sectionFrame = 0;
        var index = sectionIndexAt(readerSections, window.scrollY || 0);
        if (index < 0) return;
        var section = readerSections[index];
        if (section.id === lastSectionId) return;
        lastSectionId = section.id;
        if (window.AndroidBridge && AndroidBridge.onSectionChanged) {
            AndroidBridge.onSectionChanged(section.id, section.title, contentToken());
        }
    }
    function rebuildReaderSections() {
        var scrollTop = window.scrollY || 0;
        readerSections = Array.prototype.map.call(
            document.querySelectorAll('h1[id],h2[id],h3[id],h4[id],h5[id],h6[id],[role="heading"][id]'),
            function(node) { return { id: node.id, title: cleanFigureText((node.querySelector('.medos-heading-label') || node).textContent),
                top: node.getBoundingClientRect().top + scrollTop }; }
        ).sort(function(a, b) { return a.top - b.top; });
        reportReaderSection();
    }
    function scheduleReaderSection() {
        if (!sectionFrame) sectionFrame = window.requestAnimationFrame(reportReaderSection);
    }
    window.addEventListener('scroll', scheduleReaderSection, { passive: true });
    window.addEventListener('resize', rebuildReaderSections);
    window.addEventListener('load', rebuildReaderSections, { once: true });
    if (window.ResizeObserver) {
        new ResizeObserver(function() { rebuildReaderSections(); reportHeight(); }).observe(document.body);
    }
    rebuildReaderSections();
""".trimIndent()
