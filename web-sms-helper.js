// Optional: drop this into the hospital web app as src/lib/sms.js, then call
// queueSms(...) from any screen to send an SMS from the hospital phone.
// (The Android app already auto-queues appointment reminders and staff
// leave/HR-request updates by itself, so this is only for extra messages.)
import { base44 } from "@/api/base44Client";

export function normalizeMobile(raw) {
  const digits = String(raw || "").replace(/\D/g, "");
  return digits.length >= 10 ? digits.slice(-10) : "";
}

export async function queueSms({ to, name, type = "patient", category = "other", message, sendAfter, relatedEntity, relatedId, by }) {
  const mobile = normalizeMobile(to);
  if (!mobile || !message?.trim()) return null;
  try {
    return await base44.entities.SmsOutbox.create({
      to_mobile: mobile, recipient_name: name || "", recipient_type: type, category,
      message: message.trim(), status: "pending", send_after: sendAfter || "",
      related_entity: relatedEntity || "", related_id: relatedId || "", queued_by_name: by || "",
    });
  } catch { return null; }
}

// Example — after a bill is paid:
// queueSms({ to: patient.phone, name: patient.first_name, category: "bill_receipt",
//            message: `Thank you ${patient.first_name}. We received Rs ${amount}. - Aacharyashri Chikitsalay` });
