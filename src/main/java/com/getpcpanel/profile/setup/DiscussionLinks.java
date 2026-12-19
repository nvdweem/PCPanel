package com.getpcpanel.profile.setup;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.profile.setup.dto.ShareLinkDto;
import com.getpcpanel.util.version.UpdateSource;

/**
 * A prefilled "new discussion" link in the project's GitHub Discussions, where people share setups and device templates.
 * GitHub takes the body as a query parameter, so a file too large for it is left for the person to attach.
 */
public final class DiscussionLinks {
    /** The Discussions category for shared setups and device templates. */
    public static final String CATEGORY = "templates-and-setups";
    static final int MAX_BODY = 6000;

    private DiscussionLinks() {
    }

    public static String browse() {
        return "https://github.com/" + UpdateSource.GITHUB_REPO + "/discussions/categories/" + CATEGORY;
    }

    public static ShareLinkDto share(String title, @Nullable String description, String json) {
        var intro = StringUtils.isBlank(description) ? "" : description.strip() + "\n\n";
        var body = intro + "```json\n" + json.strip() + "\n```\n";
        var fits = encode(body).length() <= MAX_BODY;
        if (!fits) {
            body = intro + "_(Too large to paste here: attach the exported file to this post.)_\n";
        }
        var url = "https://github.com/" + UpdateSource.GITHUB_REPO + "/discussions/new?category=" + CATEGORY
                  + "&title=" + encode(title) + "&body=" + encode(body);
        return new ShareLinkDto(url, fits);
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
