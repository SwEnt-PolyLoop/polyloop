// Edited with Claude.
// Cloud Functions for PolyLoop. Each function lives in its own file and is exported here.
import { initializeApp } from "firebase-admin/app";
import { setGlobalOptions } from "firebase-functions/v2";

// Run next to the Firestore database (eur3, Belgium and the Netherlands).
setGlobalOptions({ region: "europe-west1" });

// Lets the functions use the Admin SDK (e.g. Firebase Auth) with the project's own credentials.
initializeApp();

export { deleteExpiredSignUpsEvery5Minutes } from "./deleteExpiredSignUps";
export { geocodeListingAddresses } from "./geocodeListingAddresses";
export { requestRental } from "./requestRental";
export { makeOffer } from "./makeOffer";
export { respondToOffer } from "./respondToOffer";
export { declineRequest } from "./declineRequest";
export { declineRequestsOutsideWindow } from "./declineRequestsOutsideWindow";
export { cancelRental } from "./cancelRental";
export { expireOffers } from "./expireOffers";
export { autoCancelRentals } from "./autoCancelRentals";
export { reserveDeposit } from "./reserveDeposit";
export { serverToday } from "./serverToday";
export { payLender } from "./payLender";
export { createWalletOnProfile } from "./createWalletOnProfile";
export { proposeSplit } from "./proposeSplit";
export { acceptSplit } from "./acceptSplit";
export { escalateDispute } from "./escalateDispute";
export { escalateDisputes } from "./escalateDisputes";
export { chargeLateFees } from "./chargeLateFees";
export { openDispute } from "./openDispute";
export { confirmReturnOk } from "./confirmReturnOk";
export { confirmHandover } from "./confirmHandover";
export { draftLlmProposal } from "./draftLlmProposal";
export { acceptLlmProposal } from "./acceptLlmProposal";
export { rejectLlmProposal } from "./rejectLlmProposal";
export { retryLlmProposal } from "./retryLlmProposal";
export { submitReview } from "./submitReview";
export { deleteListing } from "./deleteListing";
export { rechargeWallet } from "./rechargeWallet";
