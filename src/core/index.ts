import { randomUUID } from 'expo-crypto'
import { transport } from '../../modules/kivio-transport'
import { stage } from '../stage'
import { configureClientMessageUuid } from '../ui/optimisticTimeline'
import { createMobile } from './mobile'

configureClientMessageUuid(randomUUID)

export * from './types'
export const mobile = createMobile(transport, randomUUID, stage)
