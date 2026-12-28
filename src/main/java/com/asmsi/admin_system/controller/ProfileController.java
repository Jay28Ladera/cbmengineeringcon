// src/main/java/com/asmsi/admin_system/controller/ProfileController.java
package com.asmsi.admin_system.controller;

import com.asmsi.admin_system.entity.User;
import com.asmsi.admin_system.repository.UserRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.security.Principal;
import java.util.Optional;

@Controller
public class ProfileController {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;


    public ProfileController(UserRepository userRepository,
                             PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

    private void setCommon(Model model, User user) {
        if (user != null) {
            model.addAttribute("username", user.getUsername());
            model.addAttribute("displayName", user.getName());
            model.addAttribute("fullName", user.getName());
            model.addAttribute("email", user.getEmail());
            model.addAttribute("profileImageUrl", user.getProfileImageUrl());
            model.addAttribute("role", user.getRole());
            model.addAttribute("activePage", "profile");
            model.addAttribute("signatureUrl", signatures.findById(user.getId()).map(com.asmsi.admin_system.entity.UserSignature::dataUrl).orElse(null));
            model.addAttribute("canApproveQuotes", quoteApprovers.existsById(user.getId()));
            var step = loginSteps.of(user.getId());
            model.addAttribute("loginStep", step);
            model.addAttribute("stepRequired", loginSteps.isRequired());
            model.addAttribute("stepDays", loginSteps.days());
            if (step.pendingSecret != null && "APP".equals(model.getAttribute("stepSetup"))) {
                model.addAttribute("stepKey", step.pendingSecret);
                model.addAttribute("stepQr", loginSteps.qr(user.getUsername(), step.pendingSecret));
            }
            // you don't have phone in User, but HTML expects it
            model.addAttribute("phone", ""); // or store in a separate table later
        }
    }

    @GetMapping("/profile")
    public String profile(Model model, Principal principal) {
        if (principal == null) {
            return "redirect:/login";
        }

        Optional<User> optionalUser = userRepository.findByUsername(principal.getName());
        if (optionalUser.isEmpty()) {
            return "redirect:/login";
        }

        User user = optionalUser.get();
        setCommon(model, user);
        return "profile";
    }

    @org.springframework.beans.factory.annotation.Autowired
    private com.asmsi.admin_system.service.PhotoStorageService photos;
    @org.springframework.beans.factory.annotation.Autowired
    private com.asmsi.admin_system.repository.UserSignatureRepository signatures;
    @org.springframework.beans.factory.annotation.Autowired
    private com.asmsi.admin_system.repository.QuoteApproverRepository quoteApprovers;

    @org.springframework.beans.factory.annotation.Autowired
    private com.asmsi.admin_system.service.LoginStepService loginSteps;

    /** Saves the signature drawn on the pad (a PNG data URL) or an uploaded image of it. */
    @PostMapping("/profile/signature")
    public String saveSignature(Principal principal,
                                @RequestParam(required = false) String signatureData,
                                @RequestParam(required = false) MultipartFile signatureFile,
                                RedirectAttributes redirect) {
        if (principal == null) return "redirect:/login";
        User user = userRepository.findByUsername(principal.getName()).orElse(null);
        if (user == null) return "redirect:/login";
        try {
            byte[] bytes; String type;
            if (signatureFile != null && !signatureFile.isEmpty()) {
                type = signatureFile.getContentType() == null ? "" : signatureFile.getContentType().toLowerCase();
                if (!type.equals("image/png") && !type.equals("image/jpeg") && !type.equals("image/webp"))
                    throw new IllegalArgumentException("Upload the signature as a PNG, JPG or WebP picture.");
                if (signatureFile.getSize() > 1_000_000) throw new IllegalArgumentException("The signature picture must be under 1 MB.");
                bytes = signatureFile.getBytes();
            } else {
                bytes = com.asmsi.admin_system.service.SignatureImages.decodePng(signatureData);
                type = "image/png";
            }
            var sig = signatures.findById(user.getId()).orElseGet(com.asmsi.admin_system.entity.UserSignature::new);
            sig.userId = user.getId(); sig.image = bytes; sig.contentType = type; sig.updatedAt = java.time.LocalDateTime.now();
            signatures.save(sig);
            redirect.addFlashAttribute("success", "Signature saved. It will be placed on the quotations you approve.");
        } catch (IllegalArgumentException | java.io.IOException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/profile#signature";
    }

    @PostMapping("/profile/signature/remove")
    public String removeSignature(Principal principal, RedirectAttributes redirect) {
        if (principal == null) return "redirect:/login";
        userRepository.findByUsername(principal.getName()).ifPresent(u -> signatures.deleteById(u.getId()));
        redirect.addFlashAttribute("success", "Signature removed. Quotations already approved keep the signature they were approved with.");
        return "redirect:/profile#signature";
    }

    @GetMapping("/my-profile")
    public String legacyRoute() {
        return "redirect:/profile";
    }

    @PostMapping("/profile/update")
    public String updateProfile(
            Model model,
            Principal principal,
            @RequestParam String fullName,
            @RequestParam String username,
            @RequestParam String email,
            @RequestParam(required = false) String phone, // currently not saved
            @RequestParam(required = false) String currentPassword,
            @RequestParam(required = false) String newPassword,
            @RequestParam(required = false) String confirmPassword,
            @RequestParam(required = false) MultipartFile profileImage,
            HttpServletRequest httpRequest,
            RedirectAttributes redirect
    ) {
        if (principal == null) {
            return "redirect:/login";
        }

        Optional<User> optionalUser = userRepository.findByUsername(principal.getName());
        if (optionalUser.isEmpty()) {
            return "redirect:/login";
        }

        User user = optionalUser.get();

        // Validate username uniqueness if changed
        if (!username.equals(user.getUsername()) && userRepository.existsByUsername(username)) {
            model.addAttribute("error", "Username is already taken.");
            setCommon(model, user);
            return "profile";
        }

        // Validate email uniqueness if changed
        if (!email.equals(user.getEmail()) && userRepository.existsByEmail(email)) {
            model.addAttribute("error", "Email is already in use.");
            setCommon(model, user);
            return "profile";
        }

        // Update basic info
        user.setName(fullName);
        user.setUsername(username);
        user.setEmail(email);
        // (phone not saved yet – add a field in User if you want)

        // Handle password change (optional)
        boolean wantsPasswordChange = newPassword != null && !newPassword.isBlank();
        if (wantsPasswordChange) {
            if (currentPassword == null || currentPassword.isBlank()
                    || !passwordEncoder.matches(currentPassword, user.getPassword())) {
                model.addAttribute("error", "Current password is incorrect.");
                setCommon(model, user);
                return "profile";
            }

            if (!newPassword.equals(confirmPassword)) {
                model.addAttribute("error", "New password and confirmation do not match.");
                setCommon(model, user);
                return "profile";
            }

            user.setPassword(passwordEncoder.encode(newPassword));
        }

        // Profile picture (optional): kept on Cloudinary when it is set up, as Render clears its disk on each deploy.
        if (profileImage != null && !profileImage.isEmpty()) {
            try {
                user.setProfileImageUrl(photos.store(profileImage, "profile"));
            } catch (com.asmsi.admin_system.service.PhotoStorageService.PhotoException e) {
                model.addAttribute("error", e.getMessage());
                setCommon(model, user);
                return "profile";
            }
        }

        // Save user to DB
        User saved = userRepository.save(user);

        // Refresh the signed-in session so the header and a changed username take effect at once.
        Authentication current = SecurityContextHolder.getContext().getAuthentication();
        UsernamePasswordAuthenticationToken refreshed =
                new UsernamePasswordAuthenticationToken(saved, null, saved.getAuthorities());
        refreshed.setDetails(current == null ? null : current.getDetails());
        SecurityContextHolder.getContext().setAuthentication(refreshed);
        httpRequest.getSession().setAttribute(
                HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, SecurityContextHolder.getContext());

        redirect.addFlashAttribute("success", "Profile updated successfully.");
        return "redirect:/profile";
    }
}