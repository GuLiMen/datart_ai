import { MessageOutlined } from '@ant-design/icons';
import { Button, Input, message, Select, Space, Spin, Table, Typography } from 'antd';
import { request2 } from 'utils/request';
import React, { useCallback, useEffect, useMemo, useState } from 'react';
import { useSelector } from 'react-redux';
import { selectOrgId } from 'app/pages/MainPage/slice/selectors';
import { useHistory, useLocation } from 'react-router';
import * as echarts from 'echarts';

function AiChart({ result }: { result: AiChatResponse }) {
  const chartRef = React.useRef<HTMLDivElement>(null);

  React.useEffect(() => {
    if (!chartRef.current || !result?.dataframe || !result?.chartSuggestion) return;
    
    const chartType = String(result.chartSuggestion.chartType || '').toLowerCase();
    if (!['bar', 'line', 'pie'].includes(chartType)) return;

    const myChart = echarts.init(chartRef.current);
    
    const xAxisCol = result.chartSuggestion.xAxis;
    const yAxisCol = result.chartSuggestion.yAxis;
    const columns = result.dataframe.columns || [];
    
    let xIdx = 0;
    let yIdx = columns.length > 1 ? 1 : 0;
    
    columns.forEach((c, idx) => {
      const colName = c?.name?.[c.name.length - 1];
      if (colName === xAxisCol) xIdx = idx;
      if (colName === yAxisCol) yIdx = idx;
    });
    
    const rows = result.dataframe.rows || [];
    const xData = rows.map(r => String(r[xIdx] || ''));
    const yData = rows.map(r => Number(r[yIdx]) || 0);

    let option: any = {
      tooltip: { trigger: 'axis' },
      xAxis: { type: 'category', data: xData },
      yAxis: { type: 'value' },
      series: [{ type: chartType, data: yData }]
    };

    if (chartType === 'pie') {
      option = {
        tooltip: { trigger: 'item' },
        series: [{
          type: 'pie',
          data: rows.map(r => ({ name: String(r[xIdx] || ''), value: Number(r[yIdx]) || 0 }))
        }]
      };
    }

    myChart.setOption(option);
    const resize = () => myChart.resize();
    window.addEventListener('resize', resize);
    
    return () => {
      window.removeEventListener('resize', resize);
      myChart.dispose();
    };
  }, [result]);

  const chartType = String(result?.chartSuggestion?.chartType || '').toLowerCase();
  if (!['bar', 'line', 'pie'].includes(chartType)) return null;

  return <div ref={chartRef} style={{ width: '100%', height: 300, marginTop: 12, marginBottom: 12 }} />;
}

type Source = {
  id: string;
  name: string;
  type: string;
  config?: string;
  isFolder?: boolean;
};

type DataframeColumn = {
  name: string[];
};

type Dataframe = {
  columns: DataframeColumn[];
  rows: any[][];
};

type AiSelectedTable = {
  name: string;
  confidence?: number;
  reason?: string;
};

type AiTableSelection = {
  tables?: AiSelectedTable[];
  assumptions?: string[];
  needClarification?: boolean;
  clarifyingQuestion?: string;
};

type AiChatResponse = {
  dialect?: string;
  conversationId?: string;
  tableSelection?: AiTableSelection;
  sql?: string;
  dataframe?: Dataframe;
  explanation?: string;
  columnLabels?: Record<string, string>;
  chartSuggestion?: {
    chartType?: string;
    xAxis?: string;
    yAxis?: string;
  };
};

type AiConversationSummary = {
  id: string;
  title?: string;
  sourceId?: string;
  database?: string;
};

type AiChatMessage = {
  id: string;
  conversationId: string;
  role: string;
  content?: string;
  sql?: string;
  error?: string;
  createTime?: string;
};

export function AIAssistant() {
  const orgId = useSelector(selectOrgId);
  const history = useHistory();
  const location = useLocation();
  const go = useCallback(() => {
    if (!orgId) return;
    history.push(`/organizations/${orgId}/ai-assistant`);
  }, [history, orgId]);

  if (location?.pathname?.includes('/ai-assistant')) {
    return null;
  }

  return (
    <Button
      type="primary"
      shape="circle"
      icon={<MessageOutlined />}
      onClick={go}
      style={{
        position: 'fixed',
        left: '50%',
        transform: 'translateX(-50%)',
        bottom: 24,
        zIndex: 999,
      }}
    />
  );
}

export function AIAssistantPanel({
  active = true,
  chatHeight = 560,
}: {
  active?: boolean;
  chatHeight?: number | string;
}) {
  const orgId = useSelector(selectOrgId);
  const [sources, setSources] = useState<Source[]>([]);
  const [loadingSources, setLoadingSources] = useState(false);
  const [sourceId, setSourceId] = useState<string>();
  const [databases, setDatabases] = useState<string[]>([]);
  const [loadingDatabases, setLoadingDatabases] = useState(false);
  const [database, setDatabase] = useState<string>();
  const [conversationId, setConversationId] = useState<string>();
  const [conversations, setConversations] = useState<AiConversationSummary[]>([]);
  const [loadingConversations, setLoadingConversations] = useState(false);
  const [messages, setMessages] = useState<AiChatMessage[]>([]);
  const [loadingMessages, setLoadingMessages] = useState(false);
  const [question, setQuestion] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const [result, setResult] = useState<AiChatResponse | null>(null);
  const [resultMessageId, setResultMessageId] = useState<string>();
  const [pendingMessageId, setPendingMessageId] = useState<string>();
  const [thinkingIndex, setThinkingIndex] = useState(0);
  const chatRef = React.useRef<HTMLDivElement>(null);

  const allowedTypes = useMemo(
    () => new Set(['mysql', 'doris', 'clickhouse']),
    [],
  );

  const thinkingTexts = useMemo(
    () => ['理解问题', '选择表', '生成 SQL', '执行查询', '生成可视化与总结'],
    [],
  );

  const getDbType = useCallback((s: Source) => {
    const type = String(s.type || '');
    if (type.toUpperCase() !== 'JDBC') {
      return type;
    }
    try {
      const cfg = JSON.parse(s.config || '{}');
      return String(cfg?.dbType || '');
    } catch (e) {
      return '';
    }
  }, []);

  const loadSources = useCallback(async () => {
    if (!orgId) return;
    setLoadingSources(true);
    try {
      const resp = await request2<Source[]>({
        method: 'GET',
        url: `/sources`,
        params: { orgId },
      });
      if (!resp?.success) {
        message.error(resp?.message || '加载数据源失败');
        setSources([]);
        return;
      }
      const list = (resp?.data || []).filter(s => {
        const dbType = getDbType(s).toLowerCase();
        return !s.isFolder && allowedTypes.has(dbType);
      });
      setSources(list);
    } finally {
      setLoadingSources(false);
    }
  }, [allowedTypes, getDbType, orgId]);

  const loadDatabases = useCallback(async () => {
    if (!sourceId) return;
    setLoadingDatabases(true);
    try {
      const resp = await request2<string[]>({
        method: 'GET',
        url: `/data-provider/${sourceId}/databases`,
      });
      if (!resp?.success) {
        message.error(resp?.message || '加载数据库列表失败');
        setDatabases([]);
        return;
      }
      const list = (resp?.data || []).slice().sort();
      setDatabases(list);
    } finally {
      setLoadingDatabases(false);
    }
  }, [sourceId]);

  const loadConversations = useCallback(async () => {
    if (!orgId) return;
    setLoadingConversations(true);
    try {
      const resp = await request2<AiConversationSummary[]>({
        method: 'GET',
        url: `/ai/conversations`,
        params: {
          orgId,
          sourceId,
          database,
        },
      });
      if (!resp?.success) {
        message.error(resp?.message || '加载历史对话失败');
        setConversations([]);
        return;
      }
      setConversations(resp?.data || []);
    } finally {
      setLoadingConversations(false);
    }
  }, [database, orgId, sourceId]);

  const loadMessages = useCallback(
    async (cid?: string) => {
      if (!orgId || !cid) return;
      setLoadingMessages(true);
      try {
        const resp = await request2<AiChatMessage[]>({
          method: 'GET',
          url: `/ai/conversations/${cid}/messages`,
          params: { orgId },
        });
        if (!resp?.success) {
          message.error(resp?.message || '加载历史消息失败');
          setMessages([]);
          setResult(null);
          setResultMessageId(undefined);
          setPendingMessageId(undefined);
          return;
        }
        setMessages(resp?.data || []);
        setResult(null);
        setResultMessageId(undefined);
        setPendingMessageId(undefined);
      } finally {
        setLoadingMessages(false);
      }
    },
    [orgId],
  );

  useEffect(() => {
    if (!pendingMessageId) return;
    const t = setInterval(() => {
      setThinkingIndex(i => (i + 1) % thinkingTexts.length);
    }, 1200);
    return () => clearInterval(t);
  }, [pendingMessageId, thinkingTexts.length]);

  useEffect(() => {
    const el = chatRef.current;
    if (!el) return;
    el.scrollTop = el.scrollHeight;
  }, [messages, loadingMessages, pendingMessageId]);

  useEffect(() => {
    if (active) {
      loadSources();
      loadConversations();
    }
  }, [active, loadConversations, loadSources]);

  useEffect(() => {
    setDatabases([]);
    setDatabase(undefined);
    setConversationId(undefined);
    setMessages([]);
    if (sourceId) {
      loadDatabases();
    }
  }, [sourceId, loadDatabases]);

  useEffect(() => {
    if (active) {
      loadConversations();
    }
  }, [active, database, loadConversations]);

  const tableColumns = useMemo(() => {
    const cols = result?.dataframe?.columns || [];
    return cols.map((c, idx) => ({
      title:
        result?.columnLabels?.[c?.name?.[c.name.length - 1]] ||
        c?.name?.[c.name.length - 1] ||
        `col_${idx}`,
      dataIndex: `c_${idx}`,
      key: `c_${idx}`,
      ellipsis: true,
    }));
  }, [result]);

  const tableData = useMemo(() => {
    const rows = result?.dataframe?.rows || [];
    return rows.map((r, i) => {
      const obj: any = { key: i };
      r.forEach((v, idx) => {
        obj[`c_${idx}`] = v;
      });
      return obj;
    });
  }, [result]);

  const submit = useCallback(async () => {
    if (!sourceId || !database || !question.trim()) return;
    const userMsgId = `local-user-${Date.now()}`;
    const assistantMsgId = `local-assistant-${Date.now()}`;
    const q = question.trim();
    setMessages(prev => [
      ...prev,
      { id: userMsgId, conversationId: conversationId || '', role: 'user', content: q },
      { id: assistantMsgId, conversationId: conversationId || '', role: 'assistant', content: '' },
    ]);
    setPendingMessageId(assistantMsgId);
    setThinkingIndex(0);
    setQuestion('');
    setSubmitting(true);
    try {
      const resp = await request2<AiChatResponse>({
        method: 'POST',
        url: `/ai/chat`,
        data: {
          orgId,
          sourceId,
          database,
          question: q,
          conversationId,
        },
      });
      if (!resp?.success) {
        message.error(resp?.message || '请求失败');
        setMessages(prev =>
          prev.map(m =>
            m.id === assistantMsgId
              ? { ...m, error: resp?.message || '请求失败', content: undefined }
              : m,
          ),
        );
        setPendingMessageId(undefined);
        return;
      }
      setResult(resp.data || null);
      setResultMessageId(assistantMsgId);
      setMessages(prev =>
        prev.map(m =>
          m.id === assistantMsgId
            ? {
                ...m,
                content:
                  resp?.data?.explanation ||
                  (resp?.data?.sql ? '已生成 SQL 并执行查询。' : '完成。'),
                sql: resp?.data?.sql,
                error: undefined,
              }
            : m,
        ),
      );
      setPendingMessageId(undefined);
      const cid = resp?.data?.conversationId;
      if (cid) {
        setConversationId(cid);
        loadConversations();
      }
    } catch (e: any) {
      const err = String(e || '请求失败');
      message.error(err);
      setMessages(prev =>
        prev.map(m =>
          m.id === assistantMsgId ? { ...m, error: err, content: undefined } : m,
        ),
      );
      setPendingMessageId(undefined);
    } finally {
      setSubmitting(false);
    }
  }, [conversationId, database, loadConversations, loadMessages, orgId, question, sourceId]);

  return (
    <Space direction="vertical" style={{ width: '100%' }} size={12}>
      <Space style={{ width: '100%' }} size={8}>
        <Select
          style={{ width: 260 }}
          placeholder="选择数据源"
          loading={loadingSources}
          value={sourceId}
          onChange={v => setSourceId(v)}
          options={sources.map(s => ({
            value: s.id,
            label: `${s.name} (${getDbType(s)})`,
          }))}
          showSearch
          optionFilterProp="label"
        />
        <Select
          style={{ width: 260 }}
          placeholder="选择数据库"
          loading={loadingDatabases}
          value={database}
          onChange={v => setDatabase(v)}
          options={databases.map(db => ({ value: db, label: db }))}
          showSearch
          optionFilterProp="label"
          disabled={!sourceId}
        />
      </Space>
      <Select
        style={{ width: '100%' }}
        placeholder="历史对话"
        loading={loadingConversations}
        value={conversationId}
        onChange={v => {
          setConversationId(v);
          loadMessages(v);
        }}
        options={conversations.map(c => ({
          value: c.id,
          label: c.title || c.id,
        }))}
        allowClear
        onClear={() => {
          setConversationId(undefined);
          setMessages([]);
          setResult(null);
          setResultMessageId(undefined);
          setPendingMessageId(undefined);
        }}
        showSearch
        optionFilterProp="label"
      />
      <div
        ref={chatRef}
        style={{
          height: chatHeight,
          overflow: 'auto',
          border: '1px solid #f0f0f0',
          borderRadius: 6,
          padding: 12,
          background: '#fff',
        }}
      >
        {loadingMessages && (
          <Typography.Text type="secondary">加载历史中...</Typography.Text>
        )}
        {messages.map(m => {
          const isUser = m.role === 'user';
          const isPending = m.id === pendingMessageId;
          const bubbleStyle: React.CSSProperties = {
            maxWidth: '85%',
            padding: '10px 12px',
            borderRadius: 10,
            background: isUser ? '#e6f4ff' : '#f5f5f5',
            border: '1px solid #f0f0f0',
          };
          return (
            <div
              key={m.id}
              style={{
                display: 'flex',
                justifyContent: isUser ? 'flex-end' : 'flex-start',
                marginBottom: 10,
              }}
            >
              <div style={bubbleStyle}>
                {isPending ? (
                  <Space size={8}>
                    <Spin size="small" />
                    <span>正在思考：{thinkingTexts[thinkingIndex]}</span>
                  </Space>
                ) : (
                  <>
                    <div style={{ whiteSpace: 'pre-wrap' }}>
                      {m.content || m.error}
                    </div>
                    {!isUser && m.sql && (
                      <pre
                        style={{
                          marginTop: 8,
                          padding: 12,
                          background: '#0f172a',
                          color: '#e2e8f0',
                          borderRadius: 6,
                          overflow: 'auto',
                          maxHeight: 220,
                        }}
                      >
                        {m.sql}
                      </pre>
                    )}
                    {!isUser && result && resultMessageId === m.id && (
                      <>
                        <AiChart result={result} />
                        {(result?.dataframe?.columns?.length ?? 0) > 0 && (
                          <Table
                            size="small"
                            columns={tableColumns as any}
                            dataSource={tableData}
                            pagination={{ pageSize: 10 }}
                            scroll={{ x: true }}
                          />
                        )}
                      </>
                    )}
                  </>
                )}
              </div>
            </div>
          );
        })}
      </div>
      <Input.TextArea
        value={question}
        onChange={e => setQuestion(e.target.value)}
        placeholder="用自然语言描述你的分析诉求，例如：统计近30天各渠道订单量并按天趋势展示"
        autoSize={{ minRows: 3, maxRows: 6 }}
      />
      <Space>
        <Button
          type="primary"
          onClick={submit}
          loading={submitting}
          disabled={!sourceId || !database || !question.trim()}
        >
          发送
        </Button>
        <Button
          onClick={() => {
            setQuestion('');
            setResult(null);
            setConversationId(undefined);
            setMessages([]);
            setResultMessageId(undefined);
            setPendingMessageId(undefined);
          }}
        >
          清空
        </Button>
      </Space>
    </Space>
  );
}

export default AIAssistant;
