package com.jobtracker.dto.application;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Request to update the status of a job application")
public record UpdateStatusRequest(
        @Schema(description = "New application status", example = "Technical Test",
                allowableValues = {"RH", "Pending HR Response", "Pending Hiring Manager Response", "Technical Test", "Pending Technical Test Response", "Offer Negotiation", "Ghosting", "Rejected", "Approved", "TO_SEND_LATER"})
        String status
) {}
