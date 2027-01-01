package net.methanium.veiled.hosting;

import java.util.Objects;
import net.methanium.veiled.hosting.protocol.admission.AdmissionPolicy;

public record GuestAccess(boolean online, AdmissionPolicy admission, boolean rememberApproved, boolean allowOfflineAccounts) {
    public static final GuestAccess DEFAULT = new GuestAccess(true, AdmissionPolicy.HOST_APPROVAL, true, false);

    public GuestAccess { Objects.requireNonNull(admission); }

    public GuestAccess withOnline(boolean value) { return new GuestAccess(value, admission, rememberApproved, allowOfflineAccounts); }
    public GuestAccess withAdmission(AdmissionPolicy value) { return new GuestAccess(online, value, rememberApproved, allowOfflineAccounts); }
    public GuestAccess withRememberApproved(boolean value) { return new GuestAccess(online, admission, value, allowOfflineAccounts); }
    public GuestAccess withOfflineAccounts(boolean value) { return new GuestAccess(online, admission, rememberApproved, value); }
}
