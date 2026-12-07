import { DynamoDBStreamEvent } from "aws-lambda";
import { unmarshall } from "@aws-sdk/util-dynamodb";
import { updateStatus, putAudit } from "../../lib/dynamo";
import { CHAIN, LIFECYCLE_STATUS, parseChain } from "../../lib/constants";
import { InstructionRecord } from "../../lib/types";
import { getAdapter } from "../../lib/chains";

/**
 * Chain-agnostic relayer. One function is deployed per chain (CHAIN env) and its
 * DynamoDB Stream filter only delivers FUNDED instructions for that chain; the
 * per-record check below guards against a misconfigured filter.
 */
const CHAIN_OF_FUNCTION = parseChain(process.env.CHAIN, CHAIN.BESU);

export async function handler(event: DynamoDBStreamEvent): Promise<void> {
  for (const record of event.Records) {
    if (record.eventName !== "MODIFY" && record.eventName !== "INSERT") continue;

    const newImage = record.dynamodb?.NewImage;
    if (!newImage) continue;

    const instruction = unmarshall(newImage as any) as InstructionRecord;
    if (instruction.status !== LIFECYCLE_STATUS.FUNDED || instruction.sk !== "INSTRUCTION") continue;

    const chain = parseChain(instruction.chain, CHAIN.BESU);
    if (chain !== CHAIN_OF_FUNCTION) {
      console.warn(`Relayer(${CHAIN_OF_FUNCTION}): skipping ${instruction.pk} for chain ${chain}`);
      continue;
    }

    const instructionId = instruction.pk;
    try {
      const result = await getAdapter(chain).submit(instruction);

      await updateStatus(instructionId, LIFECYCLE_STATUS.SUBMITTED, {
        chainRef: result.chainRef,
        txHash: result.chainRef,
      });

      await putAudit({
        pk: instructionId,
        sk: `AUDIT#${Date.now()}#SUBMITTED`,
        status: LIFECYCLE_STATUS.SUBMITTED,
        timestamp: Date.now(),
        detail: result.alreadyExecuted
          ? `Already settled on ${chain}; retry recorded as submitted`
          : `Submitted to ${chain}`,
        txHash: result.chainRef,
      });

      console.log(`Relayer(${chain}): ${instructionId} submitted, ref=${result.chainRef}`);
    } catch (err: any) {
      console.error(`Relayer(${chain}) error for ${instructionId}:`, err.message);
      await updateStatus(instructionId, LIFECYCLE_STATUS.FAILED, {
        failureReason: err.message?.slice(0, 500),
      });
      await putAudit({
        pk: instructionId,
        sk: `AUDIT#${Date.now()}#FAILED`,
        status: LIFECYCLE_STATUS.FAILED,
        timestamp: Date.now(),
        detail: `Relayer submission to ${chain} failed: ${err.message?.slice(0, 200)}`,
      });
    }
  }
}
