// Edited with Claude.
// Cloud Functions for PolyLoop. Each function lives in its own file and is exported here.
import { initializeApp } from "firebase-admin/app";
import { setGlobalOptions } from "firebase-functions/v2";

// Run next to the Firestore database (eur3, Belgium and the Netherlands).
setGlobalOptions({ region: "europe-west1" });

// Lets the functions use the Admin SDK (e.g. Firebase Auth) with the project's own credentials.
initializeApp();

export { deleteExpiredSignUpsEvery5Minutes } from "./profile/deleteExpiredSignUps";
export { geocodeListingAddresses } from "./listing/geocodeListingAddresses";
export { requestRental } from "./rental/requestRental";
export { makeOffer } from "./negotiation/makeOffer";
export { respondToOffer } from "./negotiation/respondToOffer";
export { declineRequest } from "./negotiation/declineRequest";
export { declineRequestsOutsideWindow } from "./negotiation/declineRequestsOutsideWindow";
export { cancelRental } from "./rental/cancelRental";
export { expireOffers } from "./negotiation/expireOffers";
export { autoCancelRentals } from "./rental/autoCancelRentals";
export { reserveDeposit } from "./wallet/reserveDeposit";
export { serverToday } from "./shared/serverToday";
export { payLender } from "./wallet/payLender";
export { createWalletOnProfile } from "./wallet/createWalletOnProfile";
export { proposeSplit } from "./dispute/proposeSplit";
export { acceptSplit } from "./dispute/acceptSplit";
export { escalateDispute } from "./dispute/escalateDispute";
export { escalateDisputes } from "./dispute/escalateDisputes";
export { chargeLateFees } from "./rental/chargeLateFees";
export { closeUncheckedReturns } from "./handover/closeUncheckedReturnsJob";
export { openDispute } from "./dispute/openDispute";
export { confirmReturnOk } from "./handover/confirmReturnOk";
export { confirmHandover } from "./handover/confirmHandover";
export { acceptEarlyReturn } from "./handover/acceptEarlyReturn";
export { draftLlmProposal } from "./dispute/draftLlmProposal";
export { acceptLlmProposal } from "./dispute/acceptLlmProposal";
export { rejectLlmProposal } from "./dispute/rejectLlmProposal";
export { retryLlmProposal } from "./dispute/retryLlmProposal";
export { applyAdminDecision } from "./dispute/applyAdminDecision";
export { getAdminReviews } from "./dispute/getAdminReviews";
export { submitReview } from "./review/submitReview";
export { deleteListing } from "./listing/deleteListing";
export { rechargeWallet } from "./wallet/rechargeWallet";
