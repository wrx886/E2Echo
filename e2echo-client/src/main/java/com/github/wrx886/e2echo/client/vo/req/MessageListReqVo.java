package com.github.wrx886.e2echo.client.vo.req;

import java.util.List;

/**
 * 分页查询消息列表的请求体，对应服务端的 {@code POST /message/list}。
 *
 * <p>过滤条件均为可选，为 {@code null} 或空白时不参与过滤。翻页只使用单个 {@code cursor}，方向由
 * {@code order} 决定：升序取 ID 大于 cursor 的消息，降序取 ID 小于 cursor 的消息；cursor 为空表示
 * 从该方向的起点开始。</p>
 *
 * <p>消息 ID 前 16 位是定长十六进制时间戳，按时间起点拉取时用
 * {@code IdUtil.timestampPrefix(毫秒时间戳)} 生成的值作为首个 cursor，之后传每批最后一条的 ID，
 * 无需额外的时间参数。</p>
 *
 * @param fromList 发送者公钥列表，为空表示不过滤
 * @param toList   接收者信息列表，为空表示不过滤
 * @param channel  消息通道（必填）
 * @param cursor   翻页游标，为空表示不限制；升序取 ID 大于它的消息、降序取 ID 小于它的消息
 * @param order    排序方向，{@code asc} 从老到新（默认）、{@code desc} 从新到老
 * @param pageSize 每页条数，不超过 256（必填）
 */
public record MessageListReqVo(
        List<String> fromList,
        List<String> toList,
        String channel,
        String cursor,
        String order,
        Integer pageSize
) {
}
