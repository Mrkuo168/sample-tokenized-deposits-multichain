import { DynamoDBStreamEvent } from "aws-lambda";
import { unmarshall } from "@aws-sdk/util-dynamodb";
import { EventBridgeClient, PutEventsCommand } from "@aws-sdk/client-eventbridge";
import { updateStatus, putAudit } from "../../lib/dynamo";
import { CHAIN, ChainKind, LIFECYCLE_STATUS, INTENT, LifecycleStatus, parseChain } from "../../lib/constants";
import { InstructionRecord } from "../../lib/types";
import { getAdapter } from "../../lib/chains";

const EVENT_BUS_NAME = process.env.EVENT_BUS_NAME || "default";
const POLL_INTERVAL_MS = 2000;
const MAX_POLLS = 15; // 15 * 2s = 30s max
const CHAIN_OF_FUNCTION = parseChain(process.env.CHAIN, CHAIN.BESU);

const eventBridge = new EventBridgeClient({});

/**
 * Chain-agnostic watcher: confirms a SUBMITTED instruction on its ledger
 * (Besu: executed(id); Canton: a SettlementReceipt for the instruction), then
 * advances the state machine and emits the SettlementLifecycle event that the
 * stage handler consumes. Deployed once per chain (CHAIN env).
 */
export async function handler(event: DynamoDBStreamEvent): Promise<void> {
  for (const record of event.Records) {
    if (record.eventName !== "MODIFY") continue;

    const newImage = record.dynamodb?.NewImage;
    if (!newImage) continue;

    const instruction = unmarshall(newImage as any) as InstructionRecord;
    if (instruction.status !== LIFECYCLE_STATUS.SUBMITTED || instruction.sk !== "INSTRUCTION") continue;

    const chain = parseChain(instruction.chain, CHAIN.BESU);
    if (chain !== CHAIN_OF_FUNCTION) continue;

    const instructionId = instruction.pk;
    console.log(`Watcher(${chain}): polling for ${instructionId.slice(0, 10)}... execution`);

    const confirmed = await pollUntilExecuted(chain, instructionId);
    if (!confirmed) {
      console.warn(`Watcher(${chain}): ${instructionId.slice(0, 10)}... not confirmed after ${MAX_POLLS} polls`);
      continue;
    }

    const nextStatus = advanceStatus(instruction.intent);
    await updateStatus(instructionId, nextStatus);
    await putAudit({
      pk: instructionId,
      sk: `AUDIT#${Date.now()}#${nextStatus}`,
      status: nextStatus,
      timestamp: Date.now(),
      detail:
        chain === CHAIN.CANTON
          ? `Canton confirmed: SettlementReceipt for ${instructionId} is active`
          : `On-chain confirmed: executed(${instructionId}) = true`,
      txHash: instruction.chainRef || instruction.txHash,
    });

    await emitLifecycleEvent({
      instructionId,
      chain,
      status: nextStatus,
      intent: instruction.intent,
      entity: instruction.entity,
      asset: instruction.asset,
      amount: instruction.amount,
      fromParty: instruction.fromParty,
      toParty: instruction.toParty,
      cantonFromParty: instruction.cantonFromParty,
      cantonToParty: instruction.cantonToParty,
      txHash: instruction.chainRef || instruction.txHash,
    });

    console.log(`Watcher(${chain}): ${instructionId.slice(0, 10)}... → ${nextStatus}`);
  }
}

async function pollUntilExecuted(chain: ChainKind, instructionId: string): Promise<boolean> {
  const adapter = getAdapter(chain);
  for (let i = 0; i < MAX_POLLS; i++) {
    try {
      if (await adapter.isExecuted(instructionId)) return true;
    } catch (err: any) {
      console.error(`Watcher(${chain}): poll error for ${instructionId.slice(0, 10)}...`, err.message);
    }
    await new Promise((r) => setTimeout(r, POLL_INTERVAL_MS));
  }
  return false;
}

export function advanceStatus(intent: number): LifecycleStatus {
  switch (intent) {
    case INTENT.MINT_ONLY:
      return LIFECYCLE_STATUS.MINTED;
    case INTENT.BURN_AND_MINT:
      return LIFECYCLE_STATUS.TRANSFERRED;
    case INTENT.BURN_ONLY:
      return LIFECYCLE_STATUS.BURNED;
    default:
      return LIFECYCLE_STATUS.MINTED;
  }
}

export interface LifecycleEvent {
  instructionId: string;
  chain: ChainKind;
  status: string;
  intent: number;
  entity: string;
  asset: string;
  amount: string;
  fromParty: string;
  toParty: string;
  cantonFromParty?: string;
  cantonToParty?: string;
  txHash?: string;
}

async function emitLifecycleEvent(detail: LifecycleEvent): Promise<void> {
  await eventBridge.send(
    new PutEventsCommand({
      Entries: [
        {
          Source: "tokenized-cash.watcher",
          DetailType: "SettlementLifecycle",
          EventBusName: EVENT_BUS_NAME,
          Detail: JSON.stringify(detail),
        },
      ],
    })
  );
}
