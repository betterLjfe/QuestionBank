package dev.questionbank.api;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/** SPA entry points for the admin and learner frontends. */
@Controller
public class FrontendController {
    @GetMapping({ "/learn", "/learn/", "/login", "/login/", "/admin", "/admin/" })
    public String learner() {
        return "forward:/index.html";
    }
}
