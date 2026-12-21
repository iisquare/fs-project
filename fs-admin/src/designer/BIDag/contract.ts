/**
 * BI 编排节点的逻辑输入/输出契约。
 *
 * Java/Flink 的 DataStream 泛型在运行期被擦除，CDC 明细和窗口信封又都是
 * DataStream<String>。这里用不依赖运行期的逻辑形态帮助编排人员理解节点，
 * 并在连线时直接阻止明显错误的组合。
 */

export type DataShape = 'record' | 'windowBatch' | 'any' | 'none'

export interface NodeContract {
  input: DataShape
  output: DataShape
  inputText: string
  outputText: string
  description: string
}

export interface ConnectionCheck {
  valid: boolean
  message?: string
  suggestions?: string[]
}

const labels: Record<DataShape, string> = {
  record: '业务明细记录',
  windowBatch: '窗口批次信封',
  any: '任意消息或记录',
  none: '无',
}

const isConfig = (type: string) => type.endsWith('Config')
const isSource = (type: string) => type.endsWith('Source') || type.endsWith('Capture')
const isSink = (type: string) => type.endsWith('Sink')

export const contractFor = (type: string): NodeContract | null => {
  if (!type || isConfig(type)) return null
  if ('WindowTransform' === type) {
    return {
      input: 'record',
      output: 'windowBatch',
      inputText: '业务明细记录（Row / JSON 对象）',
      outputText: '窗口批次信封（windowStart、windowEnd、count、items 等）',
      description: '每次触发输出一条窗口批次，不是 items 内的单条业务记录。',
    }
  }
  if ('WindowUnwrapTransform' === type) {
    return {
      input: 'windowBatch',
      output: 'record',
      inputText: '窗口批次信封（必须包含 items 数组）',
      outputText: '展开后的业务明细记录',
      description: '按 items 数组将一条窗口信封输出为 0～N 条记录；这里的“展开”不是扩大窗口范围。',
    }
  }
  if ('KafkaSink' === type) {
    return {
      input: 'any',
      output: 'none',
      inputText: '任意可按消息发送的记录；窗口信封会作为整批 JSON 发送',
      outputText: '无（流程终点）',
      description: 'Kafka 只发送消息本身；直接连接窗口节点时，消费方必须按窗口信封解析。',
    }
  }
  if ('ConsoleSink' === type) {
    return {
      input: 'any',
      output: 'none',
      inputText: '任意记录或窗口信封',
      outputText: '无（流程终点）',
      description: '仅用于观察数据；直接接窗口节点时会打印整个批次信封。',
    }
  }
  if ('Jar' === type) {
    return {
      input: 'any',
      output: 'any',
      inputText: '由 JAR 作业实现决定',
      outputText: '由 JAR 作业实现决定',
      description: '自定义 JAR 不限制输入输出形态，可按实际实现连接明细节点或窗口展开；由实现者和编排人员保证格式一致。',
    }
  }
  if (isSink(type)) {
    return {
      input: 'record',
      output: 'none',
      inputText: '业务明细记录（一行对应一条业务对象）',
      outputText: '无（流程终点）',
      description: 'Sink 自身可以按批写入，但输入流中的每个元素必须是一条业务记录。',
    }
  }
  if (isSource(type)) {
    return {
      input: 'none',
      output: 'record',
      inputText: '无（流程起点）',
      outputText: '业务明细记录（扁平行或原始 JSON 明细）',
      description: 'Source 输出逐条记录；CDC 节点输出带 before/after/op 的原始变更记录。',
    }
  }
  return {
    input: 'record',
    output: 'record',
    inputText: '业务明细记录',
    outputText: '业务明细记录',
    description: '逐条转换节点，不改变流元素的批次/明细形态。',
  }
}

export const shapeLabel = (shape: DataShape) => labels[shape]

export const validateConnectionContract = (sourceType: string, targetType: string): ConnectionCheck => {
  if (isConfig(sourceType) || isConfig(targetType)) return { valid: true }
  const source = contractFor(sourceType)
  const target = contractFor(targetType)
  if (!source || !target) return { valid: true }
  if ('none' === source.output) {
    return {
      valid: false,
      message: `${sourceType} 是流程终点，不能继续连接 ${targetType}`,
      suggestions: ['删除这条连线；如仍要处理数据，请把下游节点接在该写入节点之前'],
    }
  }
  if ('none' === target.input) {
    return {
      valid: false,
      message: `${targetType} 是流程起点，不能接收上游数据`,
      suggestions: [isSink(targetType) ? 'Sink 只能作为终点使用' : 'Source 只能作为起点使用'],
    }
  }
  const valid = 'any' === target.input
    || 'any' === source.output
    || source.output === target.input
  if (valid) return { valid: true }

  if ('windowBatch' === source.output) {
    return {
      valid: false,
      message: `${sourceType} 输出“${labels.windowBatch}”，${targetType} 需要“${labels[target.input]}”`,
      suggestions: [
        '需要逐条处理或普通写入：先增加“窗口展开”节点',
        '需要直接交付整个窗口：可改接 KafkaSink 或控制台输出',
        '如果只是优化写入吞吐：移除窗口节点，直接连接 Sink',
      ],
    }
  }
  if ('windowBatch' === target.input) {
    return {
      valid: false,
      message: `${targetType} 只接受 WindowTransform 输出的“${labels.windowBatch}”`,
      suggestions: ['在 WindowTransform 后连接“窗口展开”节点'],
    }
  }
  return {
    valid: false,
    message: `${sourceType} 输出“${labels[source.output]}”，${targetType} 需要“${labels[target.input]}”`,
    suggestions: ['请检查上游节点类型，或增加显式转换节点后再连接'],
  }
}
