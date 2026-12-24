import { randomUUID, digestStringAsync, CryptoDigestAlgorithm } from 'expo-crypto'
import {LibrarySync} from './librarySync'
import { transport } from '../../modules/kivio-transport'
import { stage } from '../stage'
import { configureClientMessageUuid } from '../ui/optimisticTimeline'
import { createMobile } from './mobile'

configureClientMessageUuid(randomUUID)

export * from './types'
export const mobile = createMobile(transport, randomUUID, stage)
export const library = new LibrarySync(mobile, transport, randomUUID, value =>
  digestStringAsync(CryptoDigestAlgorithm.SHA256,value))
