package com.project.knowledgegraph.placement.service;

import com.project.knowledgegraph.common.DependencyException;
import com.project.knowledgegraph.resource.service.PublicPageFetcher;
import com.project.knowledgegraph.resource.service.WebPageText;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.InetAddress;

/** Reads the text of a job posting on the web. */
@Component
public class JobPageFetcher {

    private final PublicPageFetcher pages = new PublicPageFetcher();

    /** @throws IllegalArgumentException if the address is not acceptable; DependencyException if the page cannot be read */
    public String fetch(String address) {
        try {
            String text = WebPageText.of(pages.fetch(address));
            if (text.split("\\s+").length < 30) throw unreadable("The page shows almost no text without a browser");
            return text;
        } catch (IOException e) {
            throw unreadable(e.getClass() == IOException.class && e.getMessage() != null && e.getMessage().startsWith("The ") ? e.getMessage() : "The page could not be reached");
        }
    }

    private static DependencyException unreadable(String why) {
        return new DependencyException(HttpStatus.BAD_GATEWAY, why + ". Paste the text of the job description instead.");
    }

    static boolean isPublic(InetAddress address) {
        return PublicPageFetcher.isPublic(address);
    }
}
